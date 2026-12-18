package com.foreverjukebox.app.ui

import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.R
import com.foreverjukebox.app.playback.CAST_COMMAND_NAMESPACE
import com.foreverjukebox.app.cast.CastRelayClient
import com.google.android.gms.cast.framework.CastSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Mirrored tuning while a cast LOAD is in flight: defaults plus the LOAD's params, display flags kept. */
internal fun tuningForCastLoad(current: TuningState, loadTuning: ParsedTuningParams?): TuningState =
    TuningParamsCodec.mergeIntoState(TuningState(), loadTuning).copy(
        deletedEdgeIds = loadTuning?.deletedEdgeIds.orEmpty(),
        highlightAnchorBranch = current.highlightAnchorBranch,
        highlightUpcomingJump = current.highlightUpcomingJump
    )

class CastPlaybackCoordinator(
    private val castController: CastController,
    private val getState: () -> UiState,
    private val updateState: ((UiState) -> UiState) -> Unit,
    private val onCastUnavailable: () -> Unit,
    private val onSyncCastNotification: () -> Unit,
    private val scope: CoroutineScope,
    private val castRelayClient: CastRelayClient,
    private val buildUploadSource: CastLocalUploadSourceFactory,
    private val relayBaseUrl: String,
    private val hasDeleteToken: (String) -> Boolean
) {
    private var lastCastRequest: CastLoadRequest? = null
    private var castRetryUsed = false
    private var castLoadJob: Job? = null

    fun resetStatusListener() {
        castController.resetStatusListener()
    }

    fun endSession() {
        clearPendingCastRequest()
        // A build with no Cast config must not start the Cast SDK.
        if (getState().castEnabled) castController.endSession()
    }

    /** Whether a LOAD can go out now: casting is enabled and a session exists. */
    fun hasLoadableSession(): Boolean = getState().castEnabled && castController.getSession() != null

    /** Drops the last cast request so a stale track can't be retried after a disconnect. */
    fun clearPendingCastRequest() {
        castLoadJob?.cancel()
        castLoadJob = null
        lastCastRequest = null
        castRetryUsed = false
    }

    private fun castDebugFlag(): Boolean =
        shouldSendCastDebugFlag(BuildConfig.DEBUG, getState().castDebugOverlayEnabled)

    fun requestCastStatus() {
        if (!getState().castEnabled) {
            return
        }
        val session = castController.getSession() ?: return
        ensureCastStatusListener(session)
        castController.requestStatus(session, CAST_COMMAND_NAMESPACE)
    }

    /**
     * Cast a server-analyzed track: register a relay pull for [jobId] (the relay fetches the
     * analysis/audio from the jukebox server itself), then LOAD by the jobId immediately — the
     * receiver shows live progress while the job runs.
     */
    fun castTrackId(
        jobId: String,
        title: String? = null,
        artist: String? = null,
        youtubeId: String? = null,
        tuningParams: String? = null
    ) {
        castRetryUsed = false
        castTrackIdInternal(jobId, title, artist, youtubeId, tuningParams)
    }

    private fun castTrackIdInternal(
        jobId: String,
        title: String?,
        artist: String?,
        youtubeId: String?,
        tuningParams: String?
    ) {
        if (!getState().castEnabled) {
            onCastUnavailable()
            return
        }
        val currentState = getState()
        val baseUrl = currentState.baseUrl.trim()
        if (baseUrl.isBlank()) {
            return
        }
        val session = castController.getSession() ?: return
        ensureCastStatusListener(session)
        val resolvedCastTuningParams = TuningParamsCodec.buildCastLoadPayload(
            raw = tuningParams,
            receiverAudioModes = currentState.playback.castSupportedAudioModes.map { it.wireValue }
        )
        val loadTuning = TuningParamsCodec.parse(resolvedCastTuningParams)
        val normalizedJobId = jobId.trim()
        if (normalizedJobId.isBlank()) {
            return
        }
        val resolvedYoutubeId = youtubeId?.trim().orEmpty().ifBlank { null }
        lastCastRequest = CastLoadRequest.Server(normalizedJobId, title, artist, resolvedYoutubeId, tuningParams)
        updateState {
            it.copy(
                playback = it.playback.copy(
                    playMode = PlaybackMode.Jukebox,
                    hasDisplayTitle = true,
                    trackTitle = title,
                    trackArtist = artist,
                    trackDurationSeconds = null,
                    castTotalBeats = null,
                    castTotalBranches = null,
                    jukeboxAudioMode = JukeboxAudioMode.Off,
                    castAudioModeWireValue = loadTuning?.audioMode?.wireValue ?: JukeboxAudioMode.Off.wireValue,
                    castAudioModeIntensity = loadTuning?.audioModeIntensity ?: AudioModeIntensity.DEFAULT,
                    lastYouTubeId = resolvedYoutubeId,
                    lastTrackCreatedAtEpochMs = null,
                    castPlaybackState = "loading",
                    lastJobId = normalizedJobId,
                    isCastLoading = true,
                    castTransfer = CastTransfer.WaitingForReceiver(normalizedJobId),
                    analysisInFlight = false,
                    analysisCalculating = false,
                    analysisProgress = null,
                    analysisMessage = null,
                    analysisErrorMessage = null,
                    deleteEligible = false,
                    playAfterLoaded = false,
                    isRunning = true,
                    isPaused = false,
                    listenTime = "00:00:00",
                    beatsPlayed = 0
                ),
                tuning = tuningForCastLoad(it.tuning, loadTuning)
            )
        }
        onSyncCastNotification()
        castLoadJob?.cancel()
        castLoadJob = scope.launch {
            when (castRelayClient.registerPull(relayBaseUrl, normalizedJobId, baseUrl)) {
                CastRelayClient.PullResult.Ok -> castController.loadTrack(
                    session = session,
                    fingerprint = normalizedJobId,
                    title = title,
                    artist = artist,
                    tuningParams = resolvedCastTuningParams,
                    vizOptions = castLoadVizOptions(getState()),
                    debug = castDebugFlag()
                )
                CastRelayClient.PullResult.Forbidden -> postCastError(CAST_PULL_FORBIDDEN_MESSAGE)
                CastRelayClient.PullResult.Guard -> postCastError(CAST_RELAY_GUARD_MESSAGE)
                CastRelayClient.PullResult.BadRequest -> postCastError(CAST_PULL_FAILED_MESSAGE)
                CastRelayClient.PullResult.Unreachable -> postCastError(CAST_RELAY_UNREACHABLE_MESSAGE)
            }
        }
    }

    /**
     * Cast a locally analyzed track: upload its audio + analysis to the relay under [cacheKey], then
     * LOAD by `{fingerprint}`. [cacheKey] is the fingerprint verbatim (see LocalAnalysisService).
     */
    /** Returns whether the cast load was actually started; callers fall back to a device
     * load on false, so a receiver that went away between the state check and the handoff
     * cannot silently swallow a finished analysis. */
    fun castLocalTrack(
        cacheKey: String,
        sourceUri: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null
    ): Boolean {
        castRetryUsed = false
        return castLocalTrackInternal(cacheKey, sourceUri, title, artist, tuningParams)
    }

    private fun castLocalTrackInternal(
        cacheKey: String,
        sourceUri: String,
        title: String?,
        artist: String?,
        tuningParams: String?
    ): Boolean {
        if (!getState().castEnabled) {
            onCastUnavailable()
            return false
        }
        val fingerprint = cacheKey.trim()
        if (fingerprint.isBlank() || sourceUri.isBlank()) {
            return false
        }
        val session = castController.getSession() ?: return false
        ensureCastStatusListener(session)
        val currentState = getState()
        val resolvedCastTuningParams = TuningParamsCodec.buildCastLoadPayload(
            raw = tuningParams,
            receiverAudioModes = currentState.playback.castSupportedAudioModes.map { it.wireValue }
        )
        val loadTuning = TuningParamsCodec.parse(resolvedCastTuningParams)
        lastCastRequest = CastLoadRequest.Local(fingerprint, sourceUri, title, artist, tuningParams)
        updateState {
            it.copy(
                playback = it.playback.copy(
                    playMode = PlaybackMode.Jukebox,
                    hasDisplayTitle = true,
                    trackTitle = title,
                    trackArtist = artist,
                    trackDurationSeconds = null,
                    castTotalBeats = null,
                    castTotalBranches = null,
                    jukeboxAudioMode = JukeboxAudioMode.Off,
                    castAudioModeWireValue = loadTuning?.audioMode?.wireValue ?: JukeboxAudioMode.Off.wireValue,
                    castAudioModeIntensity = loadTuning?.audioModeIntensity ?: AudioModeIntensity.DEFAULT,
                    // The relay receiver reports the bare fingerprint in the status jobId field.
                    lastJobId = fingerprint,
                    lastYouTubeId = null,
                    localSourceUri = sourceUri,
                    lastTrackCreatedAtEpochMs = null,
                    castPlaybackState = "loading",
                    isCastLoading = true,
                    // Analysis → transfer handoff: the analysis pipeline is done with its fields.
                    castTransfer = CastTransfer.Uploading(fingerprint, percent = 0),
                    analysisInFlight = false,
                    analysisCalculating = false,
                    analysisProgress = null,
                    analysisMessage = null,
                    analysisErrorMessage = null,
                    deleteEligible = false,
                    playAfterLoaded = false,
                    isRunning = true,
                    isPaused = false,
                    listenTime = "00:00:00",
                    beatsPlayed = 0
                ),
                tuning = tuningForCastLoad(it.tuning, loadTuning)
            )
        }
        onSyncCastNotification()
        castLoadJob?.cancel()
        castLoadJob = scope.launch {
            performLocalUpload(session, fingerprint, sourceUri, title, artist, resolvedCastTuningParams)
        }
        return true
    }

    private suspend fun performLocalUpload(
        session: CastSession,
        fingerprint: String,
        sourceUri: String,
        title: String?,
        artist: String?,
        castTuningParams: String?
    ) {
        var lastReportedPercent = -1
        val source = try {
            buildUploadSource.build(sourceUri, fingerprint) { bytesSent, totalBytes ->
                val percent = castUploadPercent(bytesSent, totalBytes)
                // Runs on OkHttp's IO thread; updateState is a thread-safe StateFlow update. The
                // transfer guard drops stale callbacks after a cancel/replacement/phase change.
                if (percent != null && percent != lastReportedPercent) {
                    lastReportedPercent = percent
                    updateState { current ->
                        val transfer = current.playback.castTransfer
                        if (transfer is CastTransfer.Uploading && transfer.trackId == fingerprint) {
                            current.copy(
                                playback = current.playback.copy(
                                    castTransfer = transfer.copy(percent = percent)
                                )
                            )
                        } else {
                            current
                        }
                    }
                }
            }
        } catch (_: CastSourceUnavailableException) {
            postCastError(CAST_SOURCE_UNAVAILABLE_MESSAGE)
            return
        }
        if (isLocalCastFileTooLarge(source.sizeBytes)) {
            postCastError(CAST_FILE_TOO_LARGE_MESSAGE)
            return
        }
        val result = castRelayClient.uploadForCast(
            relayBaseUrl = relayBaseUrl,
            trackId = fingerprint,
            audioBody = source.audioBody,
            analysisBody = source.analysisBody
        )
        when (result) {
            CastRelayClient.UploadResult.Ok -> {
                updateState {
                    it.copy(
                        playback = it.playback.copy(
                            castTransfer = CastTransfer.WaitingForReceiver(fingerprint)
                        )
                    )
                }
                castController.loadTrack(
                    session = session,
                    fingerprint = fingerprint,
                    title = title,
                    artist = artist,
                    tuningParams = castTuningParams,
                    // Read at send time: a display option can change during the upload.
                    vizOptions = castLoadVizOptions(getState()),
                    debug = castDebugFlag()
                )
            }
            CastRelayClient.UploadResult.TooLarge -> postCastError(CAST_FILE_TOO_LARGE_MESSAGE)
            is CastRelayClient.UploadResult.Rejected -> {
                // The relay's duration cap fired at ingest — surface it through
                // the same track-length dialog a receiver-side rejection uses,
                // resetting the cast screen to its idle no-track content.
                val message = ErrorDisplay.cast(result.message, result.errorCode, CAST_TRACK_TOO_LONG_MESSAGE)
                updateState { stateAfterCastTrackRejection(it, message) }
                onSyncCastNotification()
            }
            CastRelayClient.UploadResult.Guard -> postCastError(CAST_RELAY_GUARD_MESSAGE)
            CastRelayClient.UploadResult.Unreachable -> postCastError(CAST_RELAY_UNREACHABLE_MESSAGE)
        }
    }

    private fun postCastError(message: UiText) {
        updateState {
            it.copy(
                playback = it.playback.copy(
                    isCastLoading = false,
                    castTransfer = null,
                    analysisInFlight = false,
                    castPlaybackState = "error",
                    analysisErrorMessage = message,
                    analysisErrorRetryBlocked = false
                )
            )
        }
        onSyncCastNotification()
    }

    /** Re-runs the last cast request (upload or pull) after a surfaced error. No-op when none. */
    fun retryLastCastRequest() {
        when (val request = lastCastRequest) {
            is CastLoadRequest.Local -> castLocalTrackInternal(
                request.fingerprint,
                request.sourceUri,
                request.title,
                request.artist,
                request.tuningParams
            )
            is CastLoadRequest.Server -> castTrackIdInternal(
                request.jobId,
                request.title,
                request.artist,
                request.youtubeId,
                request.tuningParams
            )
            null -> Unit
        }
    }

    /**
     * On a `cast_content_not_found` from the receiver, the relay machine restarted and wiped its
     * ephemeral files and pull registrations. Recover once per request: Local re-uploads both files,
     * Server re-POSTs the pull registration; both then re-LOAD. Returns true when a retry launched.
     */
    private fun maybeRetryContentNotFound(): Boolean {
        val request = lastCastRequest ?: return false
        if (castRetryUsed) return false
        castRetryUsed = true
        when (request) {
            is CastLoadRequest.Local -> {
                if (getState().playback.localSourceUri == null) return false
                castLocalTrackInternal(
                    request.fingerprint,
                    request.sourceUri,
                    request.title,
                    request.artist,
                    request.tuningParams
                )
            }
            is CastLoadRequest.Server -> castTrackIdInternal(
                request.jobId,
                request.title,
                request.artist,
                request.youtubeId,
                request.tuningParams
            )
        }
        return true
    }

    fun sendCastCommand(command: String): Boolean {
        if (!getState().castEnabled) {
            onCastUnavailable()
            return false
        }
        return castController.sendCommand(CAST_COMMAND_NAMESPACE, command)
    }

    fun sendCastTuningParams(tuningParams: String?) {
        if (!getState().castEnabled) {
            onCastUnavailable()
            return
        }
        val sent = castController.sendTuningParams(CAST_COMMAND_NAMESPACE, tuningParams)
        if (!sent) {
            onCastUnavailable()
        }
    }

    fun sendCastVisualizationIndex(index: Int) {
        if (!getState().castEnabled) {
            onCastUnavailable()
            return
        }
        val sent = castController.sendVisualizationIndex(CAST_COMMAND_NAMESPACE, index)
        if (!sent) {
            onCastUnavailable()
        }
    }

    fun sendCastVizOptions(
        spectrum: Boolean? = null,
        upcomingJump: Boolean? = null,
        anchorHighlight: Boolean? = null
    ) {
        if (!getState().castEnabled) {
            onCastUnavailable()
            return
        }
        val sent = castController.sendVizOptions(CAST_COMMAND_NAMESPACE, spectrum, upcomingJump, anchorHighlight)
        if (!sent) {
            onCastUnavailable()
        }
    }

    private fun ensureCastStatusListener(session: CastSession) {
        castController.ensureStatusListener(session, CAST_COMMAND_NAMESPACE, ::handleCastStatusMessage)
    }

    private fun handleCastStatusMessage(message: String) {
        val status = parseCastStatusMessage(message) ?: return
        if (status.errorCode == ErrorDisplay.CAST_CONTENT_NOT_FOUND_ERROR_CODE && maybeRetryContentNotFound()) {
            return
        }
        updateState { current ->
            val reduced = reduceCastStatus(current, status, hasDeleteToken)
            if (status.errorCode == ErrorDisplay.CAST_TRACK_TOO_LONG_ERROR_CODE ||
                status.errorCode == ErrorDisplay.CAST_TRACK_DURATION_UNKNOWN_ERROR_CODE
            ) {
                stateAfterCastTrackRejection(
                    reduced,
                    ErrorDisplay.cast(status.error, status.errorCode, CAST_TRACK_TOO_LONG_MESSAGE)
                )
            } else {
                reduced
            }
        }
        onSyncCastNotification()
    }

    /** Snapshot of the last cast request, kept for the once-only content-not-found retry. */
    private sealed interface CastLoadRequest {
        data class Local(
            val fingerprint: String,
            val sourceUri: String,
            val title: String?,
            val artist: String?,
            val tuningParams: String?
        ) : CastLoadRequest

        data class Server(
            val jobId: String,
            val title: String?,
            val artist: String?,
            val youtubeId: String?,
            val tuningParams: String?
        ) : CastLoadRequest
    }

    private companion object {
        val CAST_FILE_TOO_LARGE_MESSAGE: UiText =
            UiText.Res(R.string.cast_file_too_large, formatMegabytes(CastRelayClient.MAX_AUDIO_BYTES))
        val CAST_RELAY_UNREACHABLE_MESSAGE: UiText = UiText.Res(R.string.cast_relay_unreachable)
        val CAST_RELAY_GUARD_MESSAGE: UiText = UiText.Res(R.string.cast_relay_full)
        val CAST_SOURCE_UNAVAILABLE_MESSAGE: UiText = UiText.Res(R.string.cast_source_unavailable)
        val CAST_PULL_FORBIDDEN_MESSAGE: UiText = UiText.Res(R.string.cast_pull_forbidden)
        val CAST_PULL_FAILED_MESSAGE: UiText = UiText.Res(R.string.cast_start_failed)
        // A track-length rejection with no text: the relay and receiver own the cast duration cap.
        val CAST_TRACK_TOO_LONG_MESSAGE: UiText = UiText.Res(R.string.cast_track_too_long)
    }
}
