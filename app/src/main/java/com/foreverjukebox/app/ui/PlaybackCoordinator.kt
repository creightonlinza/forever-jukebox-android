package com.foreverjukebox.app.ui

import android.app.Application
import android.media.MediaCodec
import android.os.PowerManager
import android.os.SystemClock
import com.foreverjukebox.app.AppLog
import com.foreverjukebox.app.R
import com.foreverjukebox.app.audio.LoadingAudioFeedbackController
import com.foreverjukebox.app.autocanonizer.AutocanonizerData
import com.foreverjukebox.app.data.DeleteTokenStore
import com.foreverjukebox.app.data.HttpStatusException
import com.foreverjukebox.app.data.SOURCE_PROVIDER_YOUTUBE
import com.foreverjukebox.app.data.canonicalJobId
import com.foreverjukebox.app.data.isNotFound
import com.foreverjukebox.app.data.sourceProviderFromRaw
import com.foreverjukebox.app.engine.AnchorParam
import com.foreverjukebox.app.engine.DEFAULT_JUKEBOX_CONFIG
import com.foreverjukebox.app.engine.JukeboxConfig
import com.foreverjukebox.app.engine.JukeboxEngine
import com.foreverjukebox.app.engine.withMinimumJumpDistancePercent
import com.foreverjukebox.app.engine.VisualizationData
import com.foreverjukebox.app.playback.PlaybackController
import com.foreverjukebox.app.playback.PlaybackSessionHost
import com.foreverjukebox.app.playback.PlaybackSessionSurface
import com.foreverjukebox.app.ui.loading.LoadingStep
import com.foreverjukebox.app.ui.loading.LoadingStepId
import com.foreverjukebox.app.ui.loading.LoadingTask
import com.foreverjukebox.app.ui.loading.serverJobLoadingStep
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

// Matches the web app's poll interval.
private const val ANALYSIS_POLL_INTERVAL_MS = 1000L

internal val AUDIO_LOADING_MESSAGE: UiText = UiText.Res(R.string.loading_audio)

private fun LoadingStep.toTrackStep(): LoadingStep {
    return if (activeId == LoadingStepId.Track) this else copy(activeId = LoadingStepId.Track, progress = null, message = null)
}

// Audio decode percent drives the last step, where loading the audio is most of the wait.
private fun LoadingStep.withAudioLoadProgress(progress: Int?, message: UiText?): LoadingStep {
    if (activeId != LoadingStepId.Track || message != AUDIO_LOADING_MESSAGE || progress == null) {
        return this
    }
    return copy(progress = progress / 100f)
}

// Audio decoded again for a track whose analysis is in hand: that ends the load the decode raised.
internal fun PlaybackState.withAudioReloaded(): PlaybackState {
    val loaded = copy(audioLoaded = true, audioLoading = false)
    if (!analysisLoaded) {
        return loaded
    }
    return loaded.copy(analysisProgress = null, analysisMessage = null, analysisInFlight = false)
}

internal fun isAnalysisInProgressStatus(status: String?): Boolean {
    return status == "downloading" || status == "queued" || status == "processing"
}

// A decode failure that does NOT mean the audio file itself is bad. MediaCodec decoder
// creation/configuration can fail transiently when hardware decoders are contended or have
// been reclaimed (common while the app is backgrounded with the screen off), and an
// OutOfMemoryError reflects momentary heap pressure, not a corrupt file. Cached audio must
// not be discarded on these — the same file decodes fine once resources free up.
//
// A CodecException with the generic error code (Integer.MIN_VALUE / ERROR_UNKNOWN) is also
// treated as transient regardless of its isTransient/isRecoverable flags: vendor codecs
// report it for resource/service failures with both flags false, and it carries no evidence
// that the bitstream is bad. Genuine file corruption still surfaces as extractor/format
// errors (IllegalArgumentException, "No audio track found"), which remain non-transient.
internal fun isTransientDecodeError(error: Throwable): Boolean {
    return when (error) {
        is OutOfMemoryError -> true
        is MediaCodec.CodecException ->
            error.isTransient || error.isRecoverable || error.errorCode == Int.MIN_VALUE
        else -> false
    }
}

internal data class ResolvedLoadedTrackMeta(
    val title: String?,
    val artist: String?,
    val durationSeconds: Double?
)

/** Only a cast session that started during the engine load, and can take a LOAD, stops the device load. */
internal fun shouldHandOffAfterEngineLoad(
    castingAtStart: Boolean,
    castingNow: Boolean,
    canHandOffToCast: () -> Boolean
): Boolean = !castingAtStart && castingNow && canHandOffToCast()

/** Everything the device load needs from the engine, read inside the gated work. */
private class LoadedEngine(
    val vizData: VisualizationData?,
    val autocanonizerData: AutocanonizerData?,
    val sectionStartBeatIndices: List<Int>,
    val tuning: TuningState,
    val beatVisits: List<Int>
)

internal fun resolveLoadedTrackMeta(
    backendTrackMeta: TrackMetaJson?,
    currentPlayback: PlaybackState
): ResolvedLoadedTrackMeta {
    return ResolvedLoadedTrackMeta(
        title = backendTrackMeta?.title.takeIfNotBlank()
            ?: currentPlayback.trackTitle.takeIfNotBlank(),
        artist = backendTrackMeta?.artist.takeIfNotBlank()
            ?: currentPlayback.trackArtist.takeIfNotBlank(),
        durationSeconds = backendTrackMeta?.duration
    )
}

internal fun resolveAutocanonizerTrackDuration(
    autocanonizerTrackDuration: Double?,
    sourceDuration: Double?
): Double {
    return autocanonizerTrackDuration ?: sourceDuration ?: 0.0
}

/**
 * Playback state after the current track is cleared ahead of a new one.
 *
 * [keepLoadVisible] is set when a new load follows immediately: the reset state must
 * then already resolve as loading ([PlaybackSessionSurface.Loading]). Otherwise
 * there is a window — until the load coroutine posts its first loading event — where
 * the state resolves to Hidden, and any racing service sync (e.g. the outgoing track's
 * async stop callback) tears down the foreground service. A backgrounded app can only
 * restart it inside a brief OS exemption, and Android restricts the audio subsystem
 * (codec included) for non-foreground apps, so the load that follows would fail.
 */
internal fun PlaybackState.resetForNewTrack(keepLoadVisible: Boolean): PlaybackState {
    return copy(
        playMode = playMode,
        jukeboxAudioMode = JukeboxAudioMode.Off,
        jukeboxAudioModeIntensity = AudioModeIntensity.DEFAULT,
        canonizerFinishOutSong = canonizerFinishOutSong,
        audioLoaded = false,
        analysisLoaded = false,
        swingReady = false,
        swingProgress = null,
        wubReady = false,
        wubProgress = null,
        wubLoadingSamples = false,
        wubRenderLoadedSamples = false,
        wubRenderFailed = false,
        wubMachine = WubMachineUiState(loop = wubMachine.loop),
        playAfterLoaded = false,
        beatsPlayed = 0,
        listenTime = "00:00:00",
        trackDurationSeconds = null,
        autocanonizer = autocanonizerUiStateForTrack(0.0),
        castTotalBeats = null,
        castTotalBranches = null,
        trackTitle = null,
        trackArtist = null,
        isRunning = false,
        isPaused = false,
        vizData = null,
        autocanonizerData = null,
        currentBeatIndex = -1,
        beatVisits = emptyList(),
        canonizerOtherIndex = null,
        canonizerTileColorOverrides = emptyMap(),
        jumpLine = null,
        upcomingJump = null,
        hasDisplayTitle = false,
        lastYouTubeId = null,
        localSourceUri = null,
        lastTrackCreatedAtEpochMs = null,
        lastJobId = null,
        castPlaybackState = null,
        isCastLoading = false,
        castTransfer = null,
        deleteEligible = false,
        analysisProgress = null,
        analysisMessage = null,
        analysisErrorMessage = null,
        analysisInFlight = keepLoadVisible,
        analysisCalculating = false,
        audioLoading = false,
        loadingStep = null,
        loadSerial = loadSerial + 1,
        isCasting = isCasting,
        castDeviceName = castDeviceName
    )
}

class PlaybackCoordinator(
    private val application: Application,
    private val scope: CoroutineScope,
    private val serverGateway: ServerGateway,
    private val controller: PlaybackController,
    private val engine: JukeboxEngine,
    private val json: Json,
    private val getState: () -> UiState,
    private val updateState: ((UiState) -> UiState) -> Unit,
    private val updatePlaybackState: ((PlaybackState) -> PlaybackState) -> Unit,
    private val deleteTokens: DeleteTokenStore,
    private val onStableTrackLoaded: () -> Unit = {},
    private val onAnalysisResultApplied: (TrackAnalysisResult) -> Unit = {},
    private val audioLoadHold: AudioLoadHold = AudioLoadWakeLock(application)
) {
    private var listenTimerJob: Job? = null
    private var pollJob: Job? = null
    private var backgroundAudioLoadJob: Job? = null
    private var audioLoadInFlight = false
    private val hasNetwork get() = serverGateway.reachability.state.value.hasNetwork
    private var audioFetchFailedOffline = false
    private var lastJobId: String? = null
    private var lastPlayCountedJobId: String? = null
    private var transientDecodeFailureJobId: String? = null
    private var transientDecodeFailureAtMs = 0L
    private var transientDecodeFailureError: Throwable? = null
    private var deleteEligibilityJobId: String? = null
    private var pendingTuningParams: String? = null
    private val playbackSessionHost = PlaybackSessionHost(application)
    private val trackCacheDir = File(application.cacheDir, SERVER_TRACK_CACHE_DIR)
    val serverTrackCacheIndex = ServerTrackCacheIndex(trackCacheDir)

    init {
        scope.launch { serverTrackCacheIndex.rebuild() }
    }

    fun onCleared() {
        listenTimerJob?.cancel()
        pollJob?.cancel()
        backgroundAudioLoadJob?.cancel()
        // The owner going away releases the audio the session would control.
        playbackSessionHost.hide()
    }

    fun hasActiveServerLoadWork(): Boolean {
        return pollJob?.isActive == true || backgroundAudioLoadJob?.isActive == true || audioLoadInFlight
    }

    fun getLastJobId(): String? = lastJobId ?: getState().playback.lastJobId

    fun setLastJobId(jobId: String?) {
        lastJobId = jobId
        updatePlaybackState { it.copy(lastJobId = jobId) }
    }

    /** Tuning parked for a load that has not reached the engine yet. */
    fun getPendingTuningParams(): String? = pendingTuningParams

    fun setPendingTuningParams(raw: String?) {
        pendingTuningParams = if (!raw.isNullOrBlank()) {
            raw
        } else {
            null
        }
    }

    fun buildTuningParamsString(): String? {
        return buildTuningParamsString(
            audioModeWireValue = getState().playback.jukeboxAudioMode.wireValue,
            audioModeIntensity = getState().playback.jukeboxAudioModeIntensity
        )
    }

    /** Engine tuning paired with an audio mode the caller knows better than playback state. */
    fun buildTuningParamsString(
        audioModeWireValue: String,
        audioModeIntensity: Int
    ): String? {
        return TuningParamsCodec.buildSavedTuningParams(
            tuning = readEngineTuning(),
            audioModeWireValue = audioModeWireValue,
            audioModeIntensity = audioModeIntensity
        )
    }

    fun setAnalysisQueued(progress: Int?, message: UiText? = null) {
        applyLoadingEvent(LoadingEvent.AnalysisQueued(progress, message))
    }

    fun setAnalysisProgress(progress: Int?, message: UiText? = null) {
        val normalized = if (progress == 0 && message != AUDIO_LOADING_MESSAGE) null else progress
        applyLoadingEvent(LoadingEvent.AnalysisProgress(normalized, message))
    }

    fun setDecodeProgress(percent: Int) {
        val current = getState().playback
        if (
            current.analysisInFlight &&
            current.analysisMessage != null &&
            current.analysisMessage != AUDIO_LOADING_MESSAGE
        ) {
            return
        }
        setAnalysisProgress(percent, AUDIO_LOADING_MESSAGE)
    }

    fun setLoadingStep(step: LoadingStep?) {
        updatePlaybackState { it.copy(loadingStep = step) }
    }

    // A job id is known: the analysis steps while the server reports work, else the single cached-track
    // step. An analysis already on screen ends on its own last step.
    fun setJobLoadingStep(status: String?, progress: Double?, message: String?) {
        updatePlaybackState { playback ->
            val step = when {
                status != null && isAnalysisInProgressStatus(status) -> serverJobLoadingStep(status, progress, message)
                playback.loadingStep?.task == LoadingTask.ServerAnalysis -> playback.loadingStep.toTrackStep()
                else -> LoadingStep(LoadingTask.Track, LoadingStepId.Track)
            }
            playback.copy(loadingStep = step)
        }
    }

    // The job is done; what is left is loading the audio and the branch graph, shown on the last step.
    // The audio message lets the decode percent through, which a server status would otherwise hold back.
    private fun enterTrackStep() {
        updatePlaybackState { playback ->
            val step = playback.loadingStep
            if (step == null || step.activeId == LoadingStepId.Track) {
                playback
            } else {
                playback.copy(
                    loadingStep = step.toTrackStep(),
                    analysisMessage = if (playback.audioLoaded) playback.analysisMessage else AUDIO_LOADING_MESSAGE
                )
            }
        }
    }

    fun setAnalysisCalculating() {
        applyLoadingEvent(LoadingEvent.AnalysisCalculating)
    }

    /**
     * Drop the in-flight loading state for an attempt that ended without a loading screen to report
     * into — a cast queue failure surfaces as a toast, and anything left in flight keeps the
     * playback-change lock engaged. Clears every field that lock reads, so releasing it here does
     * not depend on which of them the attempt happened to raise. Any error already on screen stays.
     */
    fun clearAnalysisLoading() {
        applyLoadingEvent(LoadingEvent.AnalysisIdle)
    }

    fun setAnalysisError(
        message: UiText,
        cause: Throwable? = null,
        expected: Boolean = false,
        retryBlocked: Boolean = false
    ) {
        // Single chokepoint for every surfaced load/analysis error (server, cached,
        // local, playback, autocanonizer). Persisting the message here guarantees
        // the cause of any "Loading failed." is captured even on paths that have no
        // throwable to log at the call site (e.g. server-reported failures); call
        // sites that do hold one pass it so the record carries the real exception
        // chain. Every surfaced failure records a Crashlytics non-fatal — a failure
        // the user saw but that never reaches the console is invisible to remote
        // diagnostics, which is worse than issue noise. Exceptions: the benign
        // user-cancel sentinel, and callers that mark the failure [expected] — an
        // anticipated user-input condition (unsupported format, track too long) or
        // a network failure with no network on the device, already surfaced with a
        // clear message — which leaves only a breadcrumb.
        if (message != LoadingAudioFeedbackController.LOCAL_ANALYSIS_CANCELLED_MESSAGE) {
            val text = message.logText(application.resources)
            if (expected) {
                AppLog.warn(TAG, "Load/analysis error surfaced: $text", cause)
            } else {
                AppLog.error(TAG, "Load/analysis error surfaced: $text", cause)
            }
        }
        applyLoadingEvent(LoadingEvent.AnalysisError(message, retryBlocked))
    }

    fun setAnalysisError(failure: LoadFailure) {
        setAnalysisError(failure.message, retryBlocked = failure.retryBlocked)
    }

    fun clearAnalysisErrorForPlaybackStart() {
        if (getState().playback.analysisErrorMessage == null) return
        updatePlaybackState { it.copy(analysisErrorMessage = null) }
        syncPlaybackServiceSession()
    }

    fun setAudioLoading(loading: Boolean) {
        applyLoadingEvent(LoadingEvent.AudioLoading(loading))
    }

    fun startListenTimer() {
        if (listenTimerJob?.isActive == true) return
        listenTimerJob = scope.launch {
            while (coroutineContext.isActive) {
                updateListenTimeDisplay()
                delay(200)
            }
        }
    }

    fun stopListenTimer() {
        listenTimerJob?.cancel()
        listenTimerJob = null
    }

    fun startPoll(jobId: String) {
        pollJob?.cancel()
        backgroundAudioLoadJob?.cancel()
        backgroundAudioLoadJob = null
        audioLoadInFlight = false
        pollJob = scope.launch {
            try {
                // Held across the whole poll loop (requests, inter-poll delays, and the
                // final applyAnalysisResult); for a still-analyzing job this keeps the
                // CPU up for the analysis duration, bounded by the acquire timeout.
                audioLoadHold.hold {
                    pollAnalysis(jobId)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IOException) {
                AppLog.warn(TAG, "Polling failed for $jobId", error)
                val offline = isOfflineNetworkFailure(error, hasNetwork)
                setAnalysisError(ErrorDisplay.LOADING_FAILED, cause = error, expected = error.isNotFound() || offline)
            } catch (error: IllegalArgumentException) {
                AppLog.warn(TAG, "Polling failed for $jobId", error)
                setAnalysisError(ErrorDisplay.LOADING_FAILED, cause = error)
            } catch (error: IllegalStateException) {
                AppLog.warn(TAG, "Polling failed for $jobId", error)
                setAnalysisError(ErrorDisplay.LOADING_FAILED, cause = error)
            }
        }
    }

    private fun isDeviceIdle(): Boolean =
        application.getSystemService(PowerManager::class.java)?.isDeviceIdleMode == true

    // Breadcrumb stamping the power regime a load starts under, so a later failure
    // report shows whether doze was already engaged before the first codec/network
    // attempt rather than leaving that to be inferred from failure timing.
    fun logLoadPowerState(stage: String) {
        val powerManager = application.getSystemService(PowerManager::class.java)
        AppLog.warn(
            TAG,
            "$stage: deviceIdle=${powerManager?.isDeviceIdleMode} " +
                "powerSave=${powerManager?.isPowerSaveMode} " +
                "batteryUnrestricted=" +
                "${powerManager?.isIgnoringBatteryOptimizations(application.packageName)}"
        )
    }

    private fun noteTransientDecodeFailure(jobId: String, error: Throwable) {
        transientDecodeFailureJobId = jobId
        transientDecodeFailureAtMs = SystemClock.elapsedRealtime()
        transientDecodeFailureError = error
    }

    // The decode error behind an active transient-failure memo, or null when none is
    // memoed for this job. Lets outer load layers attribute a surfaced failure to the
    // blocked codec instead of whatever secondary error (typically a network failure
    // on the fallback fetch) happened to finish the flow.
    fun recentTransientDecodeFailure(jobId: String): Throwable? =
        if (hasRecentTransientDecodeFailure(jobId)) transientDecodeFailureError else null

    // Whether a decode for this job just failed on a transient/reclaim codec signature.
    // Load layers stack (cached try, loadOrPoll's cached try, fresh-file decode), and
    // each stalled codec attempt costs tens of seconds — so once one layer has hit the
    // signature, sibling layers skip their own doomed attempts instead of repeating it.
    // The memo scopes to a single load flow: resetForNewTrack clears it, so a
    // user-initiated retry or new selection always gets a real decode attempt — a
    // fully cached track must stay playable offline, and skipping its decode would
    // otherwise reroute the load through the network.
    private fun hasRecentTransientDecodeFailure(jobId: String): Boolean =
        jobId == transientDecodeFailureJobId &&
            SystemClock.elapsedRealtime() - transientDecodeFailureAtMs < TRANSIENT_DECODE_MEMO_MS

    suspend fun tryLoadCachedTrack(jobId: String): Boolean = audioLoadHold.hold {
        tryLoadCachedTrackHeld(jobId)
    }

    // Catches Throwable around audio decoding on purpose: an OutOfMemoryError (not an
    // Exception) must be treated as a transient/recoverable decode failure, not a corrupt
    // cache entry. See the catch block below.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun tryLoadCachedTrackHeld(jobId: String): Boolean {
        if (!isActiveJobId(jobId)) {
            return false
        }
        if (hasRecentTransientDecodeFailure(jobId)) {
            return false
        }
        val cached = withContext(Dispatchers.IO) {
            val analysisPath = analysisFile(jobId)
            val audioPath = audioFile(jobId)
            if (!hasCompleteServerTrackCache(cacheDir(), jobId)) {
                // The OS can evict cache files at any time.
                serverTrackCacheIndex.onTrackRemoved(jobId)
                return@withContext null
            }
            val response = readCachedAnalysis(analysisPath, json) { error ->
                AppLog.warn(TAG, "Discarding unreadable cached analysis for $jobId", error)
                serverTrackCacheIndex.onTrackRemoved(jobId)
            } ?: return@withContext null
            response to audioPath
        }
        if (cached == null) {
            return false
        }
        val (response, audioPath) = cached
        if (!isActiveJobId(jobId)) {
            return false
        }
        if (getState().playback.loadingStep == null) {
            setLoadingStep(LoadingStep(LoadingTask.Track, LoadingStepId.Track))
        }
        setAnalysisProgress(0, AUDIO_LOADING_MESSAGE)
        val decoded = try {
            // Retry transient codec failures the same way the server load path does, so a
            // momentary MediaCodec hiccup (e.g. backgrounded with the screen off) does not
            // get mistaken for a corrupt cache entry.
            decodeAudioFileWithRetry(jobId, audioPath) { percent ->
                setAnalysisProgress(percent, AUDIO_LOADING_MESSAGE)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            // Decoding failed even after retries. A transient/recoverable codec failure or
            // an OutOfMemoryError does NOT mean the file is bad — keep it and let the caller
            // re-fetch/retry rather than deleting a track the user plays daily. Only files
            // that are genuinely unreadable are discarded.
            if (isTransientDecodeError(error)) {
                AppLog.warn(
                    TAG,
                    "Transient decode failure for cached audio $jobId; keeping cache",
                    error
                )
                if (isActiveJobId(jobId)) {
                    controller.player.clear()
                }
            } else {
                discardUnusableCachedAudio(jobId, error)
            }
            return false
        }
        if (!decoded || !isActiveJobId(jobId)) {
            return false
        }
        audioLoadInFlight = false
        updatePlaybackState {
            it.copy(
                audioLoaded = true,
                audioLoading = false,
                analysisProgress = null,
                analysisMessage = null,
                analysisInFlight = false,
                analysisCalculating = false
            )
        }
        val resolvedJobId = canonicalJobId(response.id)
            ?: canonicalJobId(getState().playback.lastJobId)
            ?: jobId
        setLastJobId(resolvedJobId)
        applyAnalysisResult(response)
        return true
    }

    suspend fun clearCachedTrack(jobId: String) {
        withContext(Dispatchers.IO) {
            ignoreFailures { analysisFile(jobId).delete() }
            ignoreFailures { audioFile(jobId).delete() }
        }
        serverTrackCacheIndex.onTrackRemoved(jobId)
    }

    suspend fun updateDeleteEligibility(response: TrackAnalysisResult) {
        val jobId = canonicalJobId(response.id) ?: canonicalJobId(lastJobId) ?: return
        if (deleteEligibilityJobId == jobId) {
            return
        }
        // Read before claiming the job, so a cancelled lookup leaves the decision to the next update.
        val hasToken = deleteTokens.tokenFor(jobId) != null
        if (deleteEligibilityJobId == jobId || !isActiveJobId(jobId)) return
        val createdAt = response.createdAt
        if (createdAt.isNullOrBlank()) {
            updatePlaybackState { it.copy(deleteEligible = false) }
            deleteEligibilityJobId = null
            return
        }
        deleteEligibilityJobId = jobId
        val eligible = isDeleteEligible(parseCreatedAtEpochMs(createdAt), hasToken)
        updatePlaybackState { it.copy(deleteEligible = eligible) }
    }

    fun markDeleteEligibilityFailed(jobId: String) {
        updatePlaybackState { it.copy(deleteEligible = false) }
        deleteEligibilityJobId = jobId
    }

    suspend fun loadAudioFromJob(jobId: String): Boolean {
        if (!isActiveJobId(jobId)) {
            return false
        }
        return audioLoadHold.hold {
            loadAudioFromJobHeld(jobId)
        }
    }

    private suspend fun loadAudioFromJobHeld(jobId: String): Boolean {
        // A decode for this job just failed on a transient signature; skip the doomed
        // attempt. Callers that poll re-invoke this on their next tick, so the decode
        // happens for real once the memo window lapses.
        if (hasRecentTransientDecodeFailure(jobId)) {
            return false
        }
        val baseUrl = getState().baseUrl
        setAudioLoading(true)
        setAnalysisProgress(0, AUDIO_LOADING_MESSAGE)
        val target = audioFile(jobId)
        // A cached copy whose decode failed with a transient/reclaim codec signature
        // is still a good file; re-downloading it cannot fix the codec. Fetch only
        // when no local copy exists (downloads land atomically, so an existing file
        // is a complete one). The fetch has its own catches: a failed download never
        // touches the target, so any cached copy survives for the next attempt —
        // unlike a decode failure below, which can condemn the file itself.
        if (!target.exists()) {
            try {
                serverGateway.fetchAudioToFile(baseUrl, jobId, target)
                serverTrackCacheIndex.refresh(jobId)
            } catch (err: HttpStatusException) {
                clearFailedAudioLoad()
                if (err.statusCode == 404) {
                    return false
                }
                throw err
            } catch (err: IOException) {
                clearFailedAudioLoad()
                throw err
            }
        }
        if (!isActiveJobId(jobId)) {
            return false
        }
        try {
            val loaded = loadServerAudioFileWithRetry(jobId, target)
            if (!loaded) return false
            if (!isActiveJobId(jobId)) {
                return false
            }
            audioLoadInFlight = false
            updatePlaybackState { it.copy(audioLoaded = true, audioLoading = false) }
            syncPlaybackServiceSession()
            return true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: OutOfMemoryError) {
            // Decoding a full track to PCM can exhaust the heap. Recover the same
            // way the cached-track path does (PlaybackCoordinator.tryLoadCachedTrack)
            // rather than letting the Error propagate uncaught and kill the app.
            throw failedAudioDecode(jobId, target, err, "Out of memory while loading audio for $jobId")
        } catch (err: IOException) {
            // Extractor/decoder creation throws IOException for unreadable bytes. This
            // is a decode failure, not a fetch failure (the fetch has its own catches
            // above), so the unusable file is discarded and the next attempt downloads
            // a fresh copy instead of re-decoding the same bad bytes forever.
            throw failedAudioDecode(jobId, target, err, "Failed to read audio for $jobId")
        } catch (err: IllegalStateException) {
            // A decode failure (e.g. MediaCodec.CodecException) that survived the
            // per-attempt retries in loadServerAudioFileWithRetry.
            throw failedAudioDecode(jobId, target, err, "Failed to decode audio for $jobId")
        } catch (err: IllegalArgumentException) {
            throw failedAudioDecode(jobId, target, err, "Failed to decode audio for $jobId")
        }
    }

    // Shared teardown for a decode that failed after retries. Remaps to an IOException so
    // every caller's load-failure handling applies instead of the raw error reaching the
    // launching scope. The player is cleared only while this job still owns it — a stale
    // failure must not wipe a replacement track's loaded audio. The file is deleted only
    // for non-transient failures: a reclaim-shaped codec error or momentary heap pressure
    // says nothing about the file's integrity, while a genuinely unreadable file must go
    // so the next attempt re-downloads instead of re-decoding the same bad bytes.
    private fun failedAudioDecode(
        jobId: String,
        target: File,
        err: Throwable,
        message: String
    ): IOException {
        if (isActiveJobId(jobId)) {
            controller.player.clear()
        }
        clearFailedAudioLoad()
        if (!isTransientDecodeError(err)) {
            ignoreFailures { target.delete() }
            serverTrackCacheIndex.onTrackRemoved(jobId)
        }
        return IOException(message, err)
    }

    private suspend fun loadServerAudioFileWithRetry(jobId: String, target: File): Boolean {
        return decodeAudioFileWithRetry(jobId, target) { percent ->
            setDecodeProgress(percent)
        }
    }

    // Decode an audio file into the player, retrying transient codec failures the same way
    // for both freshly-downloaded and cached files. MediaCodec decoder creation/config can
    // fail transiently under resource pressure (e.g. backgrounded with the screen off), so a
    // single failure must not be treated as fatal. Returns true on success, false if the job
    // is no longer active, and throws the final error once retries are exhausted.
    private suspend fun decodeAudioFileWithRetry(
        jobId: String,
        file: File,
        reportProgress: (Int) -> Unit
    ): Boolean {
        // Progress callbacks are posted on the coordinator scope and the decoder has no
        // cancellation points, so a cancelled load keeps decoding — and reporting — to the
        // end. Posts are dropped once this load's job dies so an abandoned decode cannot
        // re-raise the loading overlay (and the playback-change lock) over whatever replaced
        // it, such as a track handed off to a cast receiver.
        val loadJob = currentCoroutineContext()[Job]
        var attempt = 1
        while (true) {
            try {
                withContext(Dispatchers.Default) {
                    controller.player.loadFile(file) { percent ->
                        scope.launch(Dispatchers.Main) {
                            if (loadJob?.isActive == true) {
                                reportProgress(percent)
                            }
                        }
                    }
                }
                controller.engineGate.run { engine.refreshAnchorJump() }
                transientDecodeFailureJobId = null
                transientDecodeFailureError = null
                return true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IllegalArgumentException) {
                if (!handleServerAudioDecodeFailure(jobId, attempt, error)) return false
                attempt += 1
            } catch (error: IllegalStateException) {
                if (!handleServerAudioDecodeFailure(jobId, attempt, error)) return false
                attempt += 1
            }
        }
    }

    private suspend fun handleServerAudioDecodeFailure(
        jobId: String,
        attempt: Int,
        error: Throwable
    ): Boolean {
        // Stale check before touching the player: a decode failing on behalf of an abandoned
        // load must not wipe the audio a replacement track has already loaded.
        if (!isActiveJobId(jobId)) {
            return false
        }
        controller.player.clear()
        val reclaimShaped = isTransientDecodeError(error)
        if (reclaimShaped) {
            noteTransientDecodeFailure(jobId, error)
        }
        // In deep doze a codec attempt the system cannot service — audio hardening on
        // a backgrounded app, or the CPU suspending mid-decode — fails the same way
        // (hardware or software decoder) after stalling for tens of seconds, and the
        // condition does not clear between retries. Retrying only delays the error
        // surfacing, so bail after the first such failure while the device is idle.
        if (attempt >= SERVER_AUDIO_DECODE_MAX_ATTEMPTS || (reclaimShaped && isDeviceIdle())) {
            clearFailedAudioLoad()
            throw error
        }
        setAnalysisProgress(0, AUDIO_LOADING_MESSAGE)
        // Exponential backoff: codec reclaim under memory/background pressure can take
        // several seconds to clear (screen off, app cached), so short fixed delays
        // exhaust retries before the codec is grantable again.
        delay(SERVER_AUDIO_DECODE_BASE_RETRY_DELAY_MS shl (attempt - 1))
        return isActiveJobId(jobId)
    }

    private fun clearFailedAudioLoad() {
        audioLoadInFlight = false
        updatePlaybackState { it.copy(audioLoading = false) }
        syncPlaybackServiceSession()
    }

    // Only for genuinely unreadable/corrupt cache entries (decode failed after retries with
    // a non-transient error). Transient codec/OOM failures are handled by the caller without
    // deleting the file — see tryLoadCachedTrack and isTransientDecodeError.
    private suspend fun discardUnusableCachedAudio(jobId: String, error: Throwable) {
        // error (not warn): deletes the user's cached audio, so record the cause.
        AppLog.error(TAG, "Discarding unusable cached audio for $jobId", error)
        // Clear only while this job still owns the player; a stale failure must not wipe a
        // replacement track's loaded audio. The unreadable file is deleted either way.
        if (isActiveJobId(jobId)) {
            controller.player.clear()
        }
        withContext(Dispatchers.IO) {
            ignoreFailures { audioFile(jobId).delete() }
        }
        serverTrackCacheIndex.onTrackRemoved(jobId)
    }

    suspend fun applyAnalysisResult(
        response: TrackAnalysisResult,
        canHandOffToCast: () -> Boolean = { false }
    ): Boolean {
        val responseJobId = canonicalJobId(response.id)
        if (response.id != null && (responseJobId == null || !isActiveJobId(responseJobId))) {
            return false
        }
        val result = response.result ?: return false
        updateDeleteEligibility(response)
        setAnalysisCalculating()
        val rootObj = result.jsonObject
        val trackElement = rootObj["track"] ?: rootObj["analysis"]?.jsonObject?.get("track")
        val trackMeta = trackElement?.let { json.decodeFromJsonElement(TrackMetaJson.serializer(), it) }
        val tuningParams = parseTuningParams(pendingTuningParams)
        val castingAtStart = getState().playback.isCasting
        // Null when a reset came in during the load; the reset has cleared the engine by then.
        val loaded = controller.engineGate.run {
            engine.loadAnalysis(result)
            applyEngineTuning(tuningParams)
            LoadedEngine(
                vizData = engine.getVisualizationData(),
                autocanonizerData = controller.autocanonizer.setAnalysis(result, trackMeta?.duration),
                sectionStartBeatIndices = engine.getSectionStartBeatIndices(),
                tuning = readEngineTuning(),
                beatVisits = engine.getBeatVisits()
            )
        } ?: return false
        val autocanonizerData = loaded.autocanonizerData
        controller.setCowbellSectionStartBeatIndices(loaded.sectionStartBeatIndices)
        applyTuningAudioMode(tuningParams)
        // False leaves the loaded engine to the caller, which hands the track to the cast session.
        if (shouldHandOffAfterEngineLoad(castingAtStart, getState().playback.isCasting, canHandOffToCast)) return false
        syncTuningState(loaded.tuning)
        val currentPlayback = getState().playback
        val loadedTrackMeta = resolveLoadedTrackMeta(trackMeta, currentPlayback)
        val responseSourceProvider = sourceProviderFromRaw(response.sourceProvider)
        val responseSourceId = response.sourceId?.trim().orEmpty().ifBlank { null }
        val resolvedYouTubeId = if (responseSourceProvider == SOURCE_PROVIDER_YOUTUBE) {
            responseSourceId ?: currentPlayback.lastYouTubeId
        } else {
            currentPlayback.lastYouTubeId
        }
        controller.setTrackMeta(loadedTrackMeta.title, loadedTrackMeta.artist)
        updateState {
            it.copy(
                playback = it.playback.copy(
                    analysisLoaded = true,
                    vizData = loaded.vizData,
                    beatVisits = loaded.beatVisits,
                    autocanonizerData = autocanonizerData,
                    hasDisplayTitle = !loadedTrackMeta.title.isNullOrBlank(),
                    trackDurationSeconds = loadedTrackMeta.durationSeconds,
                    autocanonizer = autocanonizerUiStateForTrack(
                        resolveAutocanonizerTrackDuration(
                            autocanonizerTrackDuration = autocanonizerData?.trackDuration,
                            sourceDuration = loadedTrackMeta.durationSeconds
                        )
                    ),
                    castTotalBeats = null,
                    castTotalBranches = null,
                    lastYouTubeId = resolvedYouTubeId,
                    trackTitle = loadedTrackMeta.title,
                    trackArtist = loadedTrackMeta.artist,
                    canonizerOtherIndex = null,
                    canonizerTileColorOverrides = controller.autocanonizer.getTileColorOverrides(),
                    analysisProgress = null,
                    analysisMessage = null,
                    analysisErrorMessage = null,
                    analysisInFlight = false,
                    analysisCalculating = false,
                    audioLoading = false,
                    isPaused = false
                )
            )
        }
        // Cleared in the same main-thread step as the write above: a cast connect reads the pick's
        // tuning from pendingTuningParams until the load is marked done, and from the engine after.
        pendingTuningParams = null
        syncPlaybackServiceSession()
        val jobId = responseJobId ?: canonicalJobId(lastJobId)
        if (jobId != null) {
            recordPlay(jobId)
        }
        if (jobId != null) {
            cacheAnalysis(jobId, response)
        }
        syncPlaybackServiceSession()
        onAnalysisResultApplied(response)
        onStableTrackLoaded()
        return true
    }

    internal fun syncPlaybackServiceSession() {
        val snapshot = resolvePlaybackSessionSnapshot(getState())
        if (snapshot.surface == PlaybackSessionSurface.Hidden) {
            playbackSessionHost.hide()
        } else {
            playbackSessionHost.show(snapshot)
        }
    }

    fun resetForNewTrack(stopPlaybackService: Boolean = true) {
        controller.autocanonizer.stop()
        controller.engineGate.reset {
            engine.clearAnalysis()
            controller.autocanonizer.reset()
            engine.updateConfig(DEFAULT_JUKEBOX_CONFIG)
        }
        pendingTuningParams = null
        audioLoadInFlight = false
        // Each load flow gets a fresh chance at the codec — see hasRecentTransientDecodeFailure.
        transientDecodeFailureJobId = null
        transientDecodeFailureError = null
        controller.wubMachine.clear()
        controller.stopExternalPlayback()
        controller.setJukeboxAudioMode(JukeboxAudioMode.Off)
        controller.setCowbellSectionStartBeatIndices(emptyList())
        controller.stopPlayback()
        controller.resetTimers()
        controller.setTrackMeta(null, null)
        if (stopPlaybackService) {
            playbackSessionHost.hide()
        }
        stopListenTimer()
        updateState {
            it.copy(
                playback = it.playback.resetForNewTrack(
                    keepLoadVisible = !stopPlaybackService
                ),
                // Note: pendingTrackName/pendingTrackArtist are intentionally NOT cleared
                // here. They are search-context metadata describing the still-visible
                // videoMatches list (which this reset leaves intact), so their lifecycle
                // is tied to the results list, not to a playback reset. They are cleared
                // where videoMatches is cleared/replaced (search start, track committed).
                search = it.search.copy(
                    spotifyLoading = false,
                    youtubeLoading = false
                )
            )
        }
        // Published right away: a track-to-track reset resolves to Loading, which keeps
        // the session in the foreground and marks the change of track for the service.
        syncPlaybackServiceSession()
        engine.stopJukebox()
        val emptyViz = VisualizationData(beats = emptyList(), edges = mutableListOf())
        updateState { it.copy(playback = it.playback.copy(vizData = emptyViz)) }
        setLastJobId(null)
        lastPlayCountedJobId = null
        deleteEligibilityJobId = null
        pollJob?.cancel()
        pollJob = null
        backgroundAudioLoadJob?.cancel()
        backgroundAudioLoadJob = null
        // The engine values the reset leaves; a deferred reset has not applied them to the engine yet.
        syncTuningState(engineTuningState(config = DEFAULT_JUKEBOX_CONFIG, computedThreshold = null))
    }

    fun refreshCacheSize() {
        scope.launch(Dispatchers.IO) {
            val sizeBytes = cacheDir().walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
            updateState { it.copy(cacheSizeBytes = sizeBytes) }
        }
    }

    fun clearCache() {
        scope.launch(Dispatchers.IO) {
            val dir = cacheDir()
            dir.listFiles()?.forEach { it.deleteRecursively() }
            serverTrackCacheIndex.onCleared()
            val sizeBytes = cacheDir().walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
            updateState { it.copy(cacheSizeBytes = sizeBytes) }
        }
    }

    fun updateListenTimeDisplay() {
        val totalSeconds = controller.getListenTimeSeconds()
        updatePlaybackState {
            it.copy(
                listenTime = formatDuration(totalSeconds),
                isRunning = controller.isPlaying(),
                isPaused = controller.isPaused()
            )
        }
    }

    fun restorePlaybackState() {
        val vizData = engine.getVisualizationData()
        val autocanonizerData = controller.autocanonizer.getData()
        val audioDuration = controller.player.getDurationSeconds()
        val hasAnalysis = vizData != null
        val hasAudio = controller.player.hasAudio() && audioDuration != null
        if (!hasAnalysis && !hasAudio) return
        val title = controller.getTrackTitle()
        val artist = controller.getTrackArtist()
        val currentTime = controller.player.getCurrentTime()
        val beatIndex = if (hasAnalysis) engine.getBeatAtTime(currentTime)?.which ?: -1 else -1
        val restoredRemix = controller.wubMachine.remix()
        updateState {
            it.copy(
                playback = it.playback.copy(
                    audioLoaded = hasAudio,
                    analysisLoaded = hasAnalysis,
                    swingReady = controller.player.hasSwingAudio(),
                    wubReady = restoredRemix != null,
                    wubMachine = restoredRemix?.let { remix ->
                        it.playback.wubMachine.copy(
                            parts = remix.parts,
                            peaks = remix.peaks,
                            durationSeconds = remix.durationSeconds,
                            positionSeconds = controller.wubMachine.position()
                        )
                    } ?: it.playback.wubMachine,
                    vizData = vizData,
                    autocanonizerData = autocanonizerData,
                    hasDisplayTitle = !title.isNullOrBlank(),
                    trackDurationSeconds = audioDuration,
                    autocanonizer = it.playback.autocanonizer.copy(
                        trackDurationSeconds = resolveAutocanonizerTrackDuration(
                            autocanonizerTrackDuration = autocanonizerData?.trackDuration,
                            sourceDuration = null
                        )
                    ),
                    castTotalBeats = null,
                    castTotalBranches = null,
                    trackTitle = title,
                    trackArtist = artist,
                    currentBeatIndex = beatIndex,
                    beatVisits = engine.getBeatVisits(),
                    canonizerOtherIndex = controller.autocanonizer.getForcedOtherIndex(),
                    canonizerTileColorOverrides = controller.autocanonizer.getTileColorOverrides(),
                    isRunning = controller.isPlaying(),
                    isPaused = controller.isPaused()
                ),
                activeTab = if (hasAnalysis) TabId.Play else it.activeTab
            )
        }
        if (controller.isPlaying()) {
            startListenTimer()
        }
        syncPlaybackServiceSession()
    }

    // Surfaces "audio unavailable" when audio cannot be made ready.
    suspend fun ensureAudioReady(): Boolean {
        audioFetchFailedOffline = false
        val ready = audioLoadHold.hold { ensureAudioReadyHeld() }
        if (!ready) setAnalysisError(UiText.Res(R.string.error_audio_unavailable), expected = audioFetchFailedOffline)
        return ready
    }

    // Catches Throwable around audio decoding on purpose: an OutOfMemoryError (not an
    // Exception) must be treated as a transient/recoverable decode failure, not a corrupt
    // cache entry. See the catch block below.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun ensureAudioReadyHeld(): Boolean {
        if (controller.player.hasAudio()) {
            return true
        }
        val playback = getState().playback
        val cachedId = playback.lastJobId ?: lastJobId
        if (cachedId.isNullOrBlank()) {
            return false
        }
        val cachedAudio = audioFile(cachedId)
        if (cachedAudio.exists()) {
            setAudioLoading(true)
            setAnalysisProgress(0, AUDIO_LOADING_MESSAGE)
            val decoded = try {
                // Retry transient codec failures the same way tryLoadCachedTrack does, so a
                // momentary MediaCodec hiccup (e.g. backgrounded with the screen off) does not
                // get mistaken for a corrupt cache entry.
                decodeAudioFileWithRetry(cachedId, cachedAudio) { percent ->
                    setDecodeProgress(percent)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                // Decoding failed even after retries. A transient/recoverable codec failure or
                // an OutOfMemoryError does NOT mean the file is bad — keep it and re-fetch from
                // the server rather than deleting a track the user plays often. Only genuinely
                // unreadable files are discarded.
                if (isTransientDecodeError(error)) {
                    AppLog.warn(
                        TAG,
                        "Transient decode failure for cached audio $cachedId; keeping cache",
                        error
                    )
                    controller.player.clear()
                } else {
                    discardUnusableCachedAudio(cachedId, error)
                }
                updatePlaybackState { it.copy(audioLoading = false, audioLoaded = false) }
                syncPlaybackServiceSession()
                return false
            }
            if (!decoded) {
                updatePlaybackState { it.copy(audioLoading = false, audioLoaded = false) }
                syncPlaybackServiceSession()
                return false
            }
            updatePlaybackState { it.withAudioReloaded() }
            syncPlaybackServiceSession()
            return true
        }
        val jobId = playback.lastJobId ?: return false
        return try {
            loadAudioFromJob(jobId).also { loaded ->
                if (loaded) updatePlaybackState { it.withAudioReloaded() }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IOException) {
            audioFetchFailedOffline = isOfflineNetworkFailure(error, hasNetwork)
            if (audioFetchFailedOffline) {
                AppLog.warn(TAG, "Failed to load audio for $jobId", error)
            } else {
                AppLog.error(TAG, "Failed to load audio for $jobId", error)
            }
            updatePlaybackState { it.copy(audioLoading = false, audioLoaded = false) }
            syncPlaybackServiceSession()
            false
        }
    }

    // Read through the same conversion the capture path uses, so a tuning string built
    // from this state and one built from the engine describe the engine identically.
    fun readEngineTuning(): TuningState = engineTuningState(
        config = engine.getConfig(),
        computedThreshold = engine.getGraphState()?.computedThreshold,
        deletedEdgeIds = getDeletedEdgeIds(),
        anchor = engine.getAnchorParam()
    )

    /** Mirrors [engineTuning] (from [readEngineTuning] inside gated work, or known reset values) into state. */
    fun syncTuningState(engineTuning: TuningState) {
        updateState { state ->
            // The receiver owns tuning while casting and reports all of it with every status.
            // The local engine is not the one playing, so none of its values may be written over
            // the mirrored ones; a cast load and the status reducer are the only writers.
            if (state.playback.isCasting) {
                return@updateState state
            }
            state.copy(tuning = tuningMirroringEngine(state.tuning, engineTuning))
        }
    }

    fun applyPlaybackMode(mode: PlaybackMode) {
        updatePlaybackState { playbackStateAfterPlayModeApplied(it, mode) }
    }

    private sealed class LoadingEvent {
        data class AnalysisQueued(val progress: Int?, val message: UiText?) : LoadingEvent()
        data class AnalysisProgress(val progress: Int?, val message: UiText?) : LoadingEvent()
        data object AnalysisCalculating : LoadingEvent()
        data class AnalysisError(val message: UiText, val retryBlocked: Boolean) : LoadingEvent()
        data class AudioLoading(val loading: Boolean) : LoadingEvent()
        object AnalysisIdle : LoadingEvent()
    }

    private fun applyLoadingEvent(event: LoadingEvent) {
        updateState { current ->
            val playback = current.playback
            current.copy(
                playback = when (event) {
                    is LoadingEvent.AnalysisQueued -> playback.copy(
                        analysisProgress = event.progress,
                        analysisMessage = event.message,
                        analysisErrorMessage = null,
                        analysisInFlight = true,
                        analysisCalculating = false
                    )
                    is LoadingEvent.AnalysisProgress -> playback.copy(
                        analysisProgress = event.progress,
                        analysisMessage = event.message,
                        analysisErrorMessage = null,
                        analysisInFlight = true,
                        analysisCalculating = false,
                        loadingStep = playback.loadingStep?.withAudioLoadProgress(event.progress, event.message)
                    )
                    LoadingEvent.AnalysisCalculating -> playback.copy(
                        analysisProgress = null,
                        analysisMessage = null,
                        analysisErrorMessage = null,
                        analysisInFlight = false,
                        analysisCalculating = true,
                        // An analysis ends on its "spinning up" step; a step already there keeps its progress.
                        loadingStep = playback.loadingStep?.toTrackStep()
                    )
                    is LoadingEvent.AnalysisError -> playback.copy(
                        analysisProgress = null,
                        analysisMessage = null,
                        analysisErrorMessage = event.message,
                        analysisErrorRetryBlocked = event.retryBlocked,
                        analysisInFlight = false,
                        analysisCalculating = false,
                        audioLoading = false,
                        loadingStep = null
                    )
                    is LoadingEvent.AudioLoading -> playback.copy(audioLoading = event.loading)
                    LoadingEvent.AnalysisIdle -> playback.copy(
                        analysisProgress = null,
                        analysisMessage = null,
                        analysisInFlight = false,
                        analysisCalculating = false,
                        audioLoading = false,
                        loadingStep = null
                    )
                }
            )
        }
        syncPlaybackServiceSession()
    }

    private inline fun ignoreFailures(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Ignore cache failures.
        }
    }

    private suspend fun pollAnalysis(jobId: String) {
        val baseUrl = getState().baseUrl
        val intervalMs = ANALYSIS_POLL_INTERVAL_MS
        while (currentCoroutineContext().isActive) {
            if (!isActiveJobId(jobId)) {
                return
            }
            val response = serverGateway.getAnalysis(baseUrl, jobId)
            if (!isActiveJobId(jobId)) {
                return
            }
            updateDeleteEligibility(response)
            when {
                response.status == "failed" -> {
                    setAnalysisError(
                        ErrorDisplay.describe(
                            raw = response.error,
                            errorCode = response.errorCode,
                            sourceProvider = response.sourceProvider,
                            fallback = ErrorDisplay.LOADING_FAILED
                        )
                    )
                    return
                }
                isAnalysisInProgressStatus(response.status) -> {
                    val progress = response.progress?.roundToInt()
                    setAnalysisProgress(progress, response.message?.let(UiText::Raw))
                    setLoadingStep(serverJobLoadingStep(response.status.orEmpty(), response.progress, response.message))
                    if (response.status != "downloading" &&
                        !getState().playback.audioLoaded &&
                        !audioLoadInFlight
                    ) {
                        audioLoadInFlight = true
                        var audioJob: Job? = null
                        audioJob = scope.launch {
                            try {
                                loadAudioFromJob(jobId)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (error: IOException) {
                                AppLog.warn(TAG, "Background audio load failed for $jobId", error)
                            } catch (error: IllegalArgumentException) {
                                AppLog.warn(TAG, "Background audio load failed for $jobId", error)
                            } catch (error: IllegalStateException) {
                                AppLog.warn(TAG, "Background audio load failed for $jobId", error)
                            } finally {
                                audioLoadInFlight = false
                                if (backgroundAudioLoadJob == audioJob) {
                                    backgroundAudioLoadJob = null
                                }
                            }
                        }
                        backgroundAudioLoadJob = audioJob
                    }
                }
                response.status == "complete" -> {
                    enterTrackStep()
                    if (!getState().playback.audioLoaded) {
                        if (audioLoadInFlight) {
                            delay(intervalMs)
                            continue
                        }
                        val loaded = loadAudioFromJob(jobId)
                        if (!loaded) {
                            delay(intervalMs)
                            continue
                        }
                    }
                    if (applyAnalysisResult(response)) {
                        return
                    }
                }
            }
            delay(intervalMs)
        }
    }

    private fun isActiveJobId(jobId: String): Boolean {
        return getState().playback.lastJobId == jobId
    }

    private fun cacheDir(): File {
        if (!trackCacheDir.exists()) {
            trackCacheDir.mkdirs()
        }
        return trackCacheDir
    }

    private fun analysisFile(jobId: String): File = serverTrackAnalysisFile(cacheDir(), jobId)

    private fun audioFile(jobId: String): File = serverTrackAudioFile(cacheDir(), jobId)

    private fun cacheAnalysis(
        jobId: String,
        response: TrackAnalysisResult
    ) {
        scope.launch(Dispatchers.IO) {
            ignoreFailures {
                val payload = json.encodeToString(response)
                writeTextAtomically(analysisFile(jobId), payload)
            }
            serverTrackCacheIndex.refresh(jobId)
        }
    }

    private fun recordPlay(jobId: String) {
        if (lastPlayCountedJobId == jobId) return
        lastPlayCountedJobId = jobId
        scope.launch {
            try {
                serverGateway.postPlay(getState().baseUrl, jobId)
            } catch (_: Exception) {
                lastPlayCountedJobId = null
            }
        }
    }

    private data class ResolvedTuningParams(
        val config: JukeboxConfig,
        val deletedEdgeIds: List<Int>,
        val anchor: AnchorParam?,
        val audioMode: JukeboxAudioMode?,
        val audioModeIntensity: Int
    )

    private companion object {
        const val TAG = "PlaybackCoordinator"
        const val SERVER_AUDIO_DECODE_MAX_ATTEMPTS = 3
        const val SERVER_AUDIO_DECODE_BASE_RETRY_DELAY_MS = 500L
        const val TRANSIENT_DECODE_MEMO_MS = 30_000L
    }

    private fun parseTuningParams(raw: String?): ResolvedTuningParams? {
        val parsed = TuningParamsCodec.parse(raw) ?: return null
        return ResolvedTuningParams(
            config = trackTuningConfig(parsed),
            deletedEdgeIds = parsed.deletedEdgeIds,
            anchor = parsed.anchor,
            audioMode = parsed.audioMode,
            audioModeIntensity = parsed.audioModeIntensity
        )
    }

    fun hasDeletedEdges(): Boolean = getDeletedEdgeIds().isNotEmpty()

    private fun getDeletedEdgeIds(): List<Int> {
        val graph = engine.getGraphState() ?: return emptyList()
        return graph.allEdges.filter { it.deleted }.map { it.id }
    }

    private fun applyEngineTuning(parsed: ResolvedTuningParams?) {
        if (parsed == null) return
        val graph = engine.getGraphState()
        if (graph != null && parsed.deletedEdgeIds.isNotEmpty()) {
            val edgeById = graph.allEdges.associateBy { it.id }
            for (id in parsed.deletedEdgeIds) {
                val edge = edgeById[id] ?: continue
                engine.deleteEdge(edge)
            }
        }
        val configChanged = parsed.config != DEFAULT_JUKEBOX_CONFIG
        val shouldRebuild = configChanged || parsed.deletedEdgeIds.isNotEmpty()
        if (configChanged) {
            engine.updateConfig(parsed.config)
        }
        if (shouldRebuild) {
            engine.rebuildGraph()
        }
        // A branch id or a custom pair that does not fit this track is ignored, as on the web.
        engine.applyAnchorParam(parsed.anchor)
    }

    private fun applyTuningAudioMode(parsed: ResolvedTuningParams?) {
        val audioMode = parsed?.audioMode ?: return
        // State records the selection either way, but the shared player is armed only
        // while jukebox owns playback; a later switch to jukebox re-arms it from state.
        if (getState().playback.playMode == PlaybackMode.Jukebox) {
            controller.setJukeboxAudioMode(audioMode, parsed.audioModeIntensity)
        }
        updatePlaybackState {
            it.copy(
                jukeboxAudioMode = audioMode,
                jukeboxAudioModeIntensity = parsed.audioModeIntensity,
                hasDisplayTitle = !it.trackTitle.isNullOrBlank()
            )
        }
    }

}

private fun String?.takeIfNotBlank(): String? = this?.trim()?.takeIf { it.isNotBlank() }

private const val MAX_RANDOM_BRANCH_DELTA = 0.2

/**
 * The engine config a track plays with: [DEFAULT_JUKEBOX_CONFIG] with the track's own saved
 * params laid over it. Every param the track does not carry stays at its default, so nothing a
 * previous track was tuned to can reach this one.
 */
internal fun trackTuningConfig(parsed: ParsedTuningParams?): JukeboxConfig {
    if (parsed == null) return DEFAULT_JUKEBOX_CONFIG
    var config = DEFAULT_JUKEBOX_CONFIG
    parsed.justBackwards?.let { value ->
        config = config.copy(justBackwards = value)
    }
    parsed.minJumpDistancePercent?.let { percent ->
        config = config.withMinimumJumpDistancePercent(percent)
    }
    parsed.removeSequentialBranches?.let { value ->
        config = config.copy(removeSequentialBranches = value)
    }
    parsed.threshold?.let { value ->
        config = config.copy(currentThreshold = value)
    }
    parsed.minProbPercent?.let { value ->
        config = config.copy(minRandomBranchChance = mapPercentToRange(value, 1.0))
    }
    parsed.maxProbPercent?.let { value ->
        config = config.copy(maxRandomBranchChance = mapPercentToRange(value, 1.0))
    }
    parsed.rampPercent?.let { value ->
        config = config.copy(
            randomBranchChanceDelta = mapPercentToRange(value, MAX_RANDOM_BRANCH_DELTA)
        )
    }
    return config
}

private fun mapPercentToRange(percent: Int, max: Double): Double {
    val safe = percent.coerceIn(0, 100)
    return (max * safe) / 100.0
}

/**
 * [current] with the engine-owned fields of [engineTuning] written over it. Deleted branches and
 * the highlight preference are kept; the anchor is mirrored so favorite drift can see it.
 */
internal fun tuningMirroringEngine(current: TuningState, engineTuning: TuningState): TuningState {
    return current.copy(
        threshold = engineTuning.threshold,
        computedThreshold = engineTuning.computedThreshold,
        minProb = engineTuning.minProb,
        maxProb = engineTuning.maxProb,
        ramp = engineTuning.ramp,
        justBackwards = engineTuning.justBackwards,
        minJumpDistancePercent = engineTuning.minJumpDistancePercent,
        removeSequential = engineTuning.removeSequential,
        anchor = engineTuning.anchor
    )
}

/**
 * Snapshot of the engine's live tuning as a [TuningState], so on-device capture flows
 * through the same serializer ([TuningParamsCodec.buildSavedTuningParams]) as cast-time
 * capture. The engine's auto sentinel (currentThreshold == 0) becomes a null threshold, which
 * is what the serializer omits `thresh` for; the percent fields rely on [TuningState]'s defaults
 * matching [JukeboxConfig]'s defaults (18/50/10) — asserted by EngineTuningStateTest.
 */
internal fun engineTuningState(
    config: JukeboxConfig,
    computedThreshold: Int?,
    deletedEdgeIds: List<Int> = emptyList(),
    anchor: AnchorParam? = null
): TuningState {
    return TuningState(
        threshold = config.currentThreshold.takeIf { it != 0 },
        computedThreshold = computedThreshold,
        minProb = valueToPercent(config.minRandomBranchChance, 1.0),
        maxProb = valueToPercent(config.maxRandomBranchChance, 1.0),
        ramp = valueToPercent(config.randomBranchChanceDelta, MAX_RANDOM_BRANCH_DELTA),
        justBackwards = config.justBackwards,
        minJumpDistancePercent = if (config.justLongBranches) config.minLongBranchPercent else 0,
        removeSequential = config.removeSequentialBranches,
        deletedEdgeIds = deletedEdgeIds,
        anchor = anchor
    )
}

private fun valueToPercent(value: Double, max: Double): Int {
    val safeValue = value.coerceIn(0.0, max)
    return ((100.0 * safeValue) / max).roundToInt()
}
