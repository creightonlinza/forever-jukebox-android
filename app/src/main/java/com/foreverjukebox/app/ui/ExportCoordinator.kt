package com.foreverjukebox.app.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import com.foreverjukebox.app.R
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import com.foreverjukebox.app.audio.BufferedAudioPlayer
import com.foreverjukebox.app.autocanonizer.CanonizerRenderPlan
import com.foreverjukebox.app.engine.AnchorEndpoints
import com.foreverjukebox.app.engine.JukeboxConfig
import com.foreverjukebox.app.engine.RandomMode
import com.foreverjukebox.app.engine.createRng
import com.foreverjukebox.app.engine.normalizeAnalysis
import com.foreverjukebox.app.export.ExportedAudioStore
import com.foreverjukebox.app.export.JukeboxPathGenerator
import com.foreverjukebox.app.export.M4aExportEncoder
import com.foreverjukebox.app.export.OfflineCanonizerRenderer
import com.foreverjukebox.app.export.OfflineJukeboxRenderer
import com.foreverjukebox.app.playback.PlaybackController
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlin.math.min

/**
 * Owns the offline audio-export pipeline: plans a fresh jukebox path from the
 * cached local analysis, renders it through the native DSP on a second player
 * instance, encodes to M4A, and publishes the result to the Music collection.
 * In Wub Machine mode the rendered remix is encoded as is, and in Autocanonizer
 * mode one pass of the canon is mixed from the track. Live playback is untouched
 * and keeps running throughout.
 */
class ExportCoordinator(
    private val scope: CoroutineScope,
    private val application: Application,
    private val controller: PlaybackController,
    private val getState: () -> UiState,
    private val updateState: ((UiState) -> UiState) -> Unit,
    private val audioLoadHold: AudioLoadHold,
    private val logError: (String, Throwable) -> Unit
) {
    private var exportJob: Job? = null

    // Bumped on every start and cancel; a job only writes export UI state
    // while its own generation is current, so a cancelled job unwinding late
    // cannot clobber the state of the export that replaced it.
    private val exportGeneration = AtomicInteger(0)

    // A killed process leaves its temp file behind, and nothing else reclaims it.
    private val staleTempFileSweep = scope.launch(Dispatchers.IO) {
        tempExportDirectory().listFiles()?.forEach { it.delete() }
    }

    fun isExporting(): Boolean = exportJob?.isActive == true

    fun startExport(durationSeconds: Int) {
        if (isExporting()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val state = getState()
        if (!shouldShowExportAction(state.appMode, state.playback, Build.VERSION.SDK_INT)) return
        when (state.playback.playMode) {
            PlaybackMode.Jukebox -> startJukeboxExport(state, durationSeconds)
            PlaybackMode.Autocanonizer -> startCanonizerExport(state)
            PlaybackMode.WubMachine -> startWubMachineExport(state)
        }
    }

    private fun startJukeboxExport(state: UiState, durationSeconds: Int) {
        val jsonPath = state.localAnalysisJsonPath
        if (jsonPath.isNullOrBlank()) {
            setError(UiText.Res(R.string.export_analysis_unavailable))
            return
        }
        if (!File(jsonPath).exists()) {
            setError(UiText.Res(R.string.export_analysis_not_cached))
            return
        }
        if (!checkExportable(controller.player, R.string.export_audio_not_ready)) return
        val request = buildRequest(state, jsonPath, clampExportDurationSeconds(durationSeconds))
        launchExport(request)
    }

    // The remix is already rendered, so the export is a straight encode of its PCM.
    private fun startWubMachineExport(state: UiState) {
        val remix = controller.wubMachine.player.audioPlayer
        if (!checkExportable(remix, R.string.export_wub_machine_not_ready)) return
        val title = exportTitle(state)
        launchExport(
            ExportRequest.WubMachine(
                displayName = ExportedAudioStore.buildDisplayName(title, ExportedAudioStore.WUB_MACHINE_SUFFIX),
                title = title,
                artist = state.playback.trackArtist
            )
        )
    }

    // The plan is taken here, so a finish-out change during the export has no effect on it.
    private fun startCanonizerExport(state: UiState) {
        val plan = controller.autocanonizer.planRender()
        if (plan == null) {
            setError(UiText.Res(R.string.export_analysis_unavailable))
            return
        }
        if (!checkExportable(controller.player, R.string.export_audio_not_ready)) return
        val title = exportTitle(state)
        launchExport(
            ExportRequest.Autocanonizer(
                plan = plan,
                displayName = ExportedAudioStore.buildDisplayName(title, ExportedAudioStore.AUTOCANONIZER_SUFFIX),
                title = title,
                artist = state.playback.trackArtist
            )
        )
    }

    private fun exportTitle(state: UiState): String? {
        return state.playback.trackTitle?.takeIf { it.isNotBlank() } ?: state.localSelectedFileName
    }

    private fun checkExportable(player: BufferedAudioPlayer, @StringRes notReadyMessage: Int): Boolean {
        val problem = when {
            !player.hasAudio() -> notReadyMessage
            player.getSampleRate() > M4aExportEncoder.MAX_AAC_SAMPLE_RATE ||
                player.getChannelCount() > M4aExportEncoder.MAX_AAC_CHANNELS -> R.string.export_format_unsupported
            else -> return true
        }
        setError(UiText.Res(problem))
        return false
    }

    private fun launchExport(request: ExportRequest) {
        val generation = exportGeneration.incrementAndGet()
        updateState { it.copy(export = ExportUiState(isExporting = true)) }
        exportJob = scope.launch(Dispatchers.Default) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runExport(request, generation)
            }
        }
    }

    fun cancelExport() {
        exportGeneration.incrementAndGet()
        exportJob?.cancel()
        exportJob = null
        updateState { it.copy(export = ExportUiState()) }
    }

    fun consumeExportResult() {
        updateState { it.copy(export = it.export.copy(completedFileName = null, errorMessage = null)) }
    }

    // Everything selection-dependent is snapshotted up front so the export is
    // unaffected by tuning or edge edits made while it runs.
    private fun buildRequest(state: UiState, jsonPath: String, durationSeconds: Int): ExportRequest {
        val engine = controller.engine
        val deletedPairs = engine.getGraphState()?.allEdges
            ?.asSequence()
            ?.filter { it.deleted }
            ?.map { it.src.which to it.dest.which }
            ?.toSet()
            .orEmpty()
        return ExportRequest.Jukebox(
            jsonPath = jsonPath,
            durationSeconds = durationSeconds,
            config = engine.getConfig(),
            deletedEdgePairs = deletedPairs,
            userAnchor = engine.getUserAnchorEdgeEndpoints(),
            sectionStartBeatIndices = engine.getSectionStartBeatIndices(),
            displayName = ExportedAudioStore.buildDisplayName(exportTitle(state)),
            title = exportTitle(state),
            artist = state.playback.trackArtist
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runExport(request: ExportRequest, generation: Int) {
        val resolver = application.contentResolver
        var pendingUri: Uri? = null
        staleTempFileSweep.join()
        val tempFile = createTempExportFile()
        try {
            audioLoadHold.holdExtending { extendTimeout ->
                renderToFile(request, tempFile, generation, extendTimeout)
                val uri = ExportedAudioStore.insertPending(
                    resolver = resolver,
                    displayName = request.displayName,
                    title = request.title,
                    artist = request.artist
                ) ?: throw IllegalStateException("Unable to create a Music entry")
                pendingUri = uri
                ExportedAudioStore.publish(resolver, uri, tempFile)
            }
            updateExportState(generation) {
                ExportUiState(isExporting = false, completedFileName = request.displayName)
            }
        } catch (cancellation: CancellationException) {
            pendingUri?.let { ExportedAudioStore.deletePending(resolver, it) }
            updateExportState(generation) { ExportUiState() }
            throw cancellation
        } catch (error: Exception) {
            logError("Audio export failed", error)
            pendingUri?.let { ExportedAudioStore.deletePending(resolver, it) }
            updateExportState(generation) { ExportUiState(errorMessage = UiText.Res(R.string.export_failed)) }
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun renderToFile(
        request: ExportRequest,
        tempFile: File,
        generation: Int,
        extendTimeout: () -> Unit
    ) {
        when (request) {
            is ExportRequest.Jukebox -> renderJukeboxToFile(request, tempFile, generation, extendTimeout)
            is ExportRequest.WubMachine -> renderWubMachineToFile(tempFile, generation, extendTimeout)
            is ExportRequest.Autocanonizer ->
                renderCanonizerToFile(request.plan, tempFile, generation, extendTimeout)
        }
    }

    private fun reportProgress(generation: Int, rendered: Long, total: Long, extendTimeout: () -> Unit) {
        val percent = if (total > 0) (rendered * 100 / total).toInt().coerceIn(0, 99) else 0
        if (getState().export.progressPercent == percent) return
        extendTimeout()
        updateExportState(generation) { it.copy(progressPercent = percent) }
    }

    // Encodes what [render] writes from an offline clone of [source] at full, un-ducked
    // volume. The encoder takes its format from the clone, so it always matches the PCM.
    private suspend fun encodeClone(
        source: BufferedAudioPlayer,
        tempFile: File,
        render: suspend (offline: BufferedAudioPlayer, encoder: M4aExportEncoder) -> Unit
    ) {
        val offline = BufferedAudioPlayer(offline = true)
        try {
            check(offline.cloneAudioFrom(source)) { "No loaded audio to export" }
            offline.setDucking(false)
            val encoder = M4aExportEncoder(
                sampleRate = offline.getSampleRate(),
                channelCount = offline.getChannelCount(),
                outputFile = tempFile
            )
            try {
                render(offline, encoder)
                encoder.finish()
            } finally {
                encoder.release()
            }
        } finally {
            offline.release()
        }
    }

    // Every effect is off, so the file holds the remix exactly as it plays.
    private suspend fun renderWubMachineToFile(
        tempFile: File,
        generation: Int,
        extendTimeout: () -> Unit
    ) = encodeClone(controller.wubMachine.player.audioPlayer, tempFile) { offline, encoder ->
        offline.setJukeboxAudioMode(JukeboxAudioMode.Off)
        val totalFrames = offline.getFrameCount().toLong()
        val chunk = ShortArray(WUB_EXPORT_CHUNK_FRAMES * offline.getChannelCount())
        var rendered = 0L
        offline.seek(0.0)
        while (rendered < totalFrames) {
            yield()
            val frames = min(WUB_EXPORT_CHUNK_FRAMES.toLong(), totalFrames - rendered).toInt()
            val got = offline.renderOffline(chunk, frames)
            check(got > 0) { "Export render made no progress" }
            encoder.writePcm(chunk, got)
            rendered += got
            reportProgress(generation, rendered, totalFrames, extendTimeout)
        }
    }

    // The clone shares the track's PCM and has every effect off, so it only reads source audio.
    private suspend fun renderCanonizerToFile(
        plan: CanonizerRenderPlan,
        tempFile: File,
        generation: Int,
        extendTimeout: () -> Unit
    ) = encodeClone(controller.player, tempFile) { offline, encoder ->
        offline.setJukeboxAudioMode(JukeboxAudioMode.Off)
        val sampleRate = offline.getSampleRate()
        val renderer = OfflineCanonizerRenderer(
            plan = plan,
            sampleRate = sampleRate,
            channelCount = offline.getChannelCount(),
            readSource = { startFrame, buffer, frames ->
                // The seek truncates to a frame; aiming at its middle keeps rounding from losing one.
                offline.seek((startFrame + 0.5) / sampleRate)
                check(offline.renderOffline(buffer, frames) == frames) { "Export render made no progress" }
            }
        )
        renderer.render(
            onPcmChunk = encoder::writePcm,
            onProgress = { rendered, total -> reportProgress(generation, rendered, total, extendTimeout) }
        )
    }

    private suspend fun renderJukeboxToFile(
        request: ExportRequest.Jukebox,
        tempFile: File,
        generation: Int,
        extendTimeout: () -> Unit
    ) {
        val analysisElement = withContext(Dispatchers.IO) {
            Json.parseToJsonElement(File(request.jsonPath).readText())
        }
        val analysis = normalizeAnalysis(analysisElement)
        check(analysis.beats.isNotEmpty()) { "Analysis contains no beats" }
        // A fresh random seed per export driving a seeded RNG: matches the web
        // app's export (each export takes a new path; the path itself is
        // internally deterministic for the chosen seed).
        val generator = JukeboxPathGenerator(
            analysis = analysis,
            config = request.config,
            deletedEdgePairs = request.deletedEdgePairs,
            userAnchor = request.userAnchor,
            rng = createRng(RandomMode.Seeded, kotlin.random.Random.nextInt())
        )
        encodeClone(controller.player, tempFile) { offline, encoder ->
            val renderer = OfflineJukeboxRenderer(
                context = application,
                offlinePlayer = offline,
                pathGenerator = generator,
                sectionStartBeatIndices = request.sectionStartBeatIndices
            )
            renderer.render(
                targetDurationSeconds = request.durationSeconds.toDouble(),
                onPcmChunk = encoder::writePcm,
                onProgress = { rendered, total -> reportProgress(generation, rendered, total, extendTimeout) }
            )
        }
    }

    private fun updateExportState(generation: Int, transform: (ExportUiState) -> ExportUiState) {
        if (exportGeneration.get() != generation) return
        updateState { it.copy(export = transform(it.export)) }
    }

    // The system may delete cache files during a long render when storage is low,
    // so the temp file lives outside the cache.
    private fun tempExportDirectory(): File = File(application.noBackupFilesDir, TEMP_EXPORT_DIR)

    private fun createTempExportFile(): File {
        val directory = tempExportDirectory()
        directory.mkdirs()
        return File(directory, "${UUID.randomUUID()}.m4a")
    }

    private fun setError(message: UiText) {
        updateState { it.copy(export = it.export.copy(errorMessage = message)) }
    }

    private sealed interface ExportRequest {
        val displayName: String
        val title: String?
        val artist: String?

        data class Jukebox(
            val jsonPath: String,
            val durationSeconds: Int,
            val config: JukeboxConfig,
            val deletedEdgePairs: Set<Pair<Int, Int>>,
            val userAnchor: AnchorEndpoints?,
            val sectionStartBeatIndices: List<Int>,
            override val displayName: String,
            override val title: String?,
            override val artist: String?
        ) : ExportRequest

        data class WubMachine(
            override val displayName: String,
            override val title: String?,
            override val artist: String?
        ) : ExportRequest

        data class Autocanonizer(
            val plan: CanonizerRenderPlan,
            override val displayName: String,
            override val title: String?,
            override val artist: String?
        ) : ExportRequest
    }

    private companion object {
        const val TEMP_EXPORT_DIR = "export"
        const val WUB_EXPORT_CHUNK_FRAMES = 4096
    }
}
