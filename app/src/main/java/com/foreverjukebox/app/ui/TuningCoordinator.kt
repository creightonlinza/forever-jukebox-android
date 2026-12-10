package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.AppPreferences
import com.foreverjukebox.app.data.LOCAL_TRACK_ID_PREFIX
import com.foreverjukebox.app.engine.DEFAULT_JUKEBOX_CONFIG
import com.foreverjukebox.app.engine.JukeboxConfig
import com.foreverjukebox.app.engine.JukeboxEngine
import com.foreverjukebox.app.engine.MAX_THRESHOLD
import com.foreverjukebox.app.engine.MIN_THRESHOLD
import com.foreverjukebox.app.engine.VisualizationData
import com.foreverjukebox.app.engine.withMinimumJumpDistancePercent
import com.foreverjukebox.app.playback.EngineLoadGate
import kotlin.math.roundToInt

internal data class CastTuningUpdate(
    val nextTuning: TuningState,
    val castParams: String?
)

/**
 * The `thresh` value that asks the receiver to let the track decide. Needed because omitting the key
 * on a partial update means "leave it as it is" rather than "return to auto".
 */
internal const val AUTO_THRESHOLD_WIRE_VALUE = 0

internal fun buildCastTuningResetParams(
    defaultConfig: JukeboxConfig = DEFAULT_JUKEBOX_CONFIG,
    randomBranchDeltaPercentScale: Double,
    preservedAudioModeWireValue: String = JukeboxAudioMode.Off.wireValue,
    preservedAudioModeIntensity: Int = AudioModeIntensity.DEFAULT
): String {
    val minProb = (defaultConfig.minRandomBranchChance * 100.0).roundToInt().coerceIn(0, 100)
    val maxProb = (defaultConfig.maxRandomBranchChance * 100.0).roundToInt().coerceIn(0, 100)
    val ramp = (defaultConfig.randomBranchChanceDelta * randomBranchDeltaPercentScale)
        .roundToInt()
        .coerceIn(0, 100)
    val params = mutableListOf(
        "jb=${if (defaultConfig.justBackwards) 1 else 0}",
        "bl=${if (defaultConfig.justLongBranches) defaultConfig.minLongBranchPercent else 0}",
        "sq=${if (defaultConfig.removeSequentialBranches) 0 else 1}",
        // Reset means auto, the same as it does on device.
        "thresh=$AUTO_THRESHOLD_WIRE_VALUE",
        "bp=$minProb,$maxProb,$ramp",
        "d=",
        // An empty `ab` clears the anchor; without the key the receiver keeps the one in force.
        "ab="
    )
    // A branch-only reset must not disturb the receiver's audio mode, so the current
    // mode is re-sent. `ai` must accompany it: `am` without `ai` resets intensity.
    params.add(
        TuningParamsCodec.buildAudioModeParam(preservedAudioModeWireValue)
            ?: TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Off)
    )
    AudioModeIntensity.wireParamOrNull(
        JukeboxAudioMode.fromWireValue(preservedAudioModeWireValue),
        preservedAudioModeIntensity
    )?.let { params.add(it) }
    return params.joinToString("&")
}

internal fun buildCastAudioModeResetParams(currentAudioModeWireValue: String): String? {
    return if (isAudioModeOff(currentAudioModeWireValue)) {
        null
    } else {
        TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Off)
    }
}

/**
 * Normalizes the tuning dialog's fraction-scaled values into the percent-scaled fields
 * TuningState stores. Shared by the cast update builder and the `tune` analytics diff so
 * the two can never disagree about whether a control actually changed.
 */
internal fun TuningState.withAppliedTuning(
    threshold: Int?,
    minProb: Double,
    maxProb: Double,
    ramp: Double,
    highlightAnchorBranch: Boolean,
    justBackwards: Boolean,
    minJumpDistancePercent: Int,
    removeSequentialBranches: Boolean,
    randomBranchDeltaPercentScale: Double
): TuningState = copy(
    threshold = threshold?.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD),
    minProb = (minProb * 100.0).roundToInt().coerceIn(0, 100),
    maxProb = (maxProb * 100.0).roundToInt().coerceIn(0, 100),
    ramp = (ramp * randomBranchDeltaPercentScale).roundToInt().coerceIn(0, 100),
    highlightAnchorBranch = highlightAnchorBranch,
    justBackwards = justBackwards,
    minJumpDistancePercent = minJumpDistancePercent,
    removeSequential = removeSequentialBranches
)

internal fun buildCastTuningUpdate(
    currentTuning: TuningState,
    currentAudioMode: JukeboxAudioMode = JukeboxAudioMode.Off,
    currentAudioModeWireValue: String = currentAudioMode.wireValue,
    currentAudioModeIntensity: Int = AudioModeIntensity.DEFAULT,
    threshold: Int?,
    minProb: Double,
    maxProb: Double,
    ramp: Double,
    highlightAnchorBranch: Boolean,
    justBackwards: Boolean,
    minJumpDistancePercent: Int,
    removeSequentialBranches: Boolean,
    randomBranchDeltaPercentScale: Double,
    audioMode: JukeboxAudioMode = JukeboxAudioMode.Off,
    audioModeWireValue: String = audioMode.wireValue,
    audioModeIntensity: Int = AudioModeIntensity.DEFAULT
): CastTuningUpdate {
    val nextTuning = currentTuning.withAppliedTuning(
        threshold = threshold,
        minProb = minProb,
        maxProb = maxProb,
        ramp = ramp,
        highlightAnchorBranch = highlightAnchorBranch,
        justBackwards = justBackwards,
        minJumpDistancePercent = minJumpDistancePercent,
        removeSequentialBranches = removeSequentialBranches,
        randomBranchDeltaPercentScale = randomBranchDeltaPercentScale
    )
    val params = mutableListOf<String>()
    if (currentTuning.justBackwards != nextTuning.justBackwards) {
        params.add("jb=${if (nextTuning.justBackwards) 1 else 0}")
    }
    if (currentTuning.minJumpDistancePercent != nextTuning.minJumpDistancePercent) {
        params.add("bl=${nextTuning.minJumpDistancePercent}")
    }
    if (currentTuning.removeSequential != nextTuning.removeSequential) {
        params.add("sq=${if (nextTuning.removeSequential) 0 else 1}")
    }
    if (currentTuning.threshold != nextTuning.threshold) {
        // Omission means "unchanged" on a partial update, so returning to auto needs a value the
        // receiver reads as auto rather than no key at all.
        params.add("thresh=${nextTuning.threshold ?: AUTO_THRESHOLD_WIRE_VALUE}")
    }
    if (currentTuning.branchProbabilityFields() != nextTuning.branchProbabilityFields()) {
        params.add("bp=${nextTuning.minProb},${nextTuning.maxProb},${nextTuning.ramp}")
    }
    val currentCastAudioMode = currentAudioModeWireValue.trim()
    val nextCastAudioMode = audioModeWireValue.trim()
    val nextMode = JukeboxAudioMode.fromWireValue(nextCastAudioMode)
    val nextIntensity = if (nextMode?.supportsIntensity == true) {
        AudioModeIntensity.clamp(audioModeIntensity)
    } else {
        AudioModeIntensity.DEFAULT
    }
    // The receiver applies intensity only alongside an `am` param, so an
    // intensity-only change must re-send the unchanged mode. With `am` present,
    // a missing `ai` means the default, so `ai=100` is never sent.
    if (currentCastAudioMode != nextCastAudioMode || currentAudioModeIntensity != nextIntensity) {
        TuningParamsCodec.buildAudioModeParam(nextCastAudioMode)?.let { params.add(it) }
        AudioModeIntensity.wireParamOrNull(nextMode, nextIntensity)?.let { params.add(it) }
    }
    val castParams = params.joinToString("&").ifBlank { null }
    return CastTuningUpdate(nextTuning = nextTuning, castParams = castParams)
}

/** The display options a Tuning Apply changes; a null option is unchanged. */
internal data class DisplayOptionsChange(val upcomingJump: Boolean?, val anchorHighlight: Boolean?) {
    val isEmpty: Boolean get() = upcomingJump == null && anchorHighlight == null
}

internal fun displayOptionsChange(
    current: TuningState,
    highlightUpcomingJump: Boolean,
    highlightAnchorBranch: Boolean
) = DisplayOptionsChange(
    upcomingJump = highlightUpcomingJump.takeIf { it != current.highlightUpcomingJump },
    anchorHighlight = highlightAnchorBranch.takeIf { it != current.highlightAnchorBranch }
)

internal data class SavedAudioMode(val wireValue: String, val intensity: Int)

/**
 * The audio mode ([wireValue]) a cast commit saves. The receiver plays no phone-only mode (swing,
 * eight_bit), so when it reports off and off is saved, a saved mode outside a known
 * [receiverAudioModes] list is kept. A receiver mode turned off is saved as off.
 */
internal fun castCommitAudioMode(
    wireValue: String,
    intensity: Int,
    savedParams: String?,
    receiverAudioModes: List<AudioModeOption>,
    receiverWireValue: String = wireValue
): SavedAudioMode {
    val receiverValue = SavedAudioMode(wireValue, intensity)
    if (!isAudioModeOff(wireValue) || !isAudioModeOff(receiverWireValue) || receiverAudioModes.isEmpty()) {
        return receiverValue
    }
    val saved = TuningParamsCodec.parse(savedParams) ?: return receiverValue
    val savedMode = saved.audioMode?.takeIf { it != JukeboxAudioMode.Off } ?: return receiverValue
    if (receiverAudioModes.any { it.wireValue == savedMode.wireValue }) return receiverValue
    return SavedAudioMode(savedMode.wireValue, saved.audioModeIntensity)
}

/**
 * Saved-tuning key for the current Local-mode track. On-device the playback state carries the
 * `local-`-prefixed id directly; while casting a local track the receiver reports the bare
 * cache fingerprint as the job id (see castLocalTrackInternal), so the prefix is restored.
 */
internal fun localTrackTuningId(state: UiState): String? {
    if (state.appMode != AppMode.Local) return null
    val playback = state.playback
    val lastJobId = playback.lastJobId?.takeIf { it.isNotBlank() } ?: return null
    if (lastJobId.startsWith(LOCAL_TRACK_ID_PREFIX)) {
        return lastJobId
    }
    if (playback.isCasting && !playback.localSourceUri.isNullOrBlank()) {
        return LOCAL_TRACK_ID_PREFIX + lastJobId
    }
    return null
}

private data class CastBranchProbabilityFields(
    val minProb: Int,
    val maxProb: Int,
    val ramp: Int
)

private fun TuningState.branchProbabilityFields(): CastBranchProbabilityFields {
    return CastBranchProbabilityFields(
        minProb = minProb,
        maxProb = maxProb,
        ramp = ramp
    )
}

/** What a rebuild's caller needs from the engine, read inside the gated work. */
private class RebuiltGraph(val vizData: VisualizationData?, val engineTuning: TuningState)

class TuningCoordinator(
    private val engine: JukeboxEngine,
    private val engineGate: EngineLoadGate,
    private val preferences: AppPreferences,
    private val playbackCoordinator: PlaybackCoordinator,
    private val castPlaybackCoordinator: CastPlaybackCoordinator,
    private val getState: () -> UiState,
    private val updateState: ((UiState) -> UiState) -> Unit,
    private val randomBranchDeltaPercentScale: Double,
    private val persistLocalTrackTuning: suspend (localId: String, params: String?) -> Unit,
    private val readSavedTuningParams: suspend () -> String?,
    private val onTuningCommitted: (params: String?) -> Unit
) {
    private fun currentLocalTrackId(): String? = localTrackTuningId(getState())

    /**
     * Single exit for every apply and reset, so the local track's saved-tuning file and the
     * active playlist entry always record the same params. The two sinks never overlap: a
     * local track id exists only in Local mode, and playlist entries carry tuning only for
     * server tracks.
     */
    // Both sinks are resolved before the file write suspends, so a track change during it cannot redirect them.
    private suspend fun commitTuningParams(params: String?) {
        val localId = currentLocalTrackId()
        onTuningCommitted(params)
        localId?.let { persistLocalTrackTuning(it, params) }
    }

    /**
     * False when a track reset came during a local apply. Only the display options (upcoming-jump
     * highlight) are written when it came before the rebuild ended; after that, the state and saved
     * params were written for the track before the reset, and the caller must write nothing more.
     */
    suspend fun applyTuning(
        threshold: Int?,
        minProb: Double,
        maxProb: Double,
        ramp: Double,
        highlightAnchorBranch: Boolean,
        highlightUpcomingJump: Boolean,
        justBackwards: Boolean,
        minJumpDistancePercent: Int,
        removeSequentialBranches: Boolean,
        audioMode: JukeboxAudioMode,
        audioModeWireValue: String = audioMode.wireValue,
        audioModeIntensity: Int = AudioModeIntensity.DEFAULT
    ): Boolean {
        val token = engineGate.token()
        // A change is saved; while casting it also goes to the receiver. An unchanged value can be the receiver's.
        val displayChange = displayOptionsChange(getState().tuning, highlightUpcomingJump, highlightAnchorBranch)
        updateState { it.copy(tuning = it.tuning.copy(highlightUpcomingJump = highlightUpcomingJump)) }
        displayChange.upcomingJump?.let { preferences.setHighlightUpcomingJump(it) }
        if (getState().playback.isCasting) {
            displayChange.anchorHighlight?.let { enabled ->
                updateState { it.copy(tuning = it.tuning.copy(highlightAnchorBranch = enabled)) }
                preferences.setHighlightAnchorBranch(enabled)
            }
            if (!displayChange.isEmpty) {
                castPlaybackCoordinator.sendCastVizOptions(
                    upcomingJump = displayChange.upcomingJump,
                    anchorHighlight = displayChange.anchorHighlight
                )
            }
            applyCastTuning(
                threshold = threshold,
                minProb = minProb,
                maxProb = maxProb,
                ramp = ramp,
                highlightAnchorBranch = highlightAnchorBranch,
                justBackwards = justBackwards,
                minJumpDistancePercent = minJumpDistancePercent,
                removeSequentialBranches = removeSequentialBranches,
                audioMode = audioMode,
                audioModeWireValue = audioModeWireValue,
                audioModeIntensity = audioModeIntensity
            )
            return true
        }
        return applyLocalTuning(
            token = token,
            threshold = threshold,
            minProb = minProb,
            maxProb = maxProb,
            ramp = ramp,
            highlightAnchorBranch = highlightAnchorBranch,
            justBackwards = justBackwards,
            minJumpDistancePercent = minJumpDistancePercent,
            removeSequentialBranches = removeSequentialBranches,
            audioMode = audioMode,
            audioModeIntensity = audioModeIntensity
        )
    }

    suspend fun resetBranchTuningDefaults() {
        if (getState().playback.isCasting) {
            resetCastBranchTuningDefaults()
            return
        }
        resetLocalTuningDefaults()
    }

    suspend fun resetCastAudioModeDefaults() {
        val currentState = getState()
        buildCastAudioModeResetParams(currentState.playback.castAudioModeWireValue)
            ?.let { castPlaybackCoordinator.sendCastTuningParams(it) }
        // Branch tuning survives an audio-only reset, so re-persist it without am/ai.
        commitTuningParams(TuningParamsCodec.buildSavedTuningParams(tuning = currentState.tuning))
        castPlaybackCoordinator.requestCastStatus()
    }

    suspend fun commitCurrentTuning() {
        commitTuningParams(playbackCoordinator.buildTuningParamsString())
    }

    private suspend fun applyCastTuning(
        threshold: Int?,
        minProb: Double,
        maxProb: Double,
        ramp: Double,
        highlightAnchorBranch: Boolean,
        justBackwards: Boolean,
        minJumpDistancePercent: Int,
        removeSequentialBranches: Boolean,
        audioMode: JukeboxAudioMode,
        audioModeWireValue: String,
        audioModeIntensity: Int
    ) {
        val currentState = getState()
        val castUpdate = buildCastTuningUpdate(
            currentTuning = currentState.tuning,
            currentAudioMode = currentState.playback.jukeboxAudioMode,
            currentAudioModeWireValue = currentState.playback.castAudioModeWireValue,
            currentAudioModeIntensity = currentState.playback.castAudioModeIntensity,
            threshold = threshold,
            minProb = minProb,
            maxProb = maxProb,
            ramp = ramp,
            highlightAnchorBranch = highlightAnchorBranch,
            justBackwards = justBackwards,
            minJumpDistancePercent = minJumpDistancePercent,
            removeSequentialBranches = removeSequentialBranches,
            randomBranchDeltaPercentScale = randomBranchDeltaPercentScale,
            audioMode = audioMode,
            audioModeWireValue = audioModeWireValue,
            audioModeIntensity = audioModeIntensity
        )
        if (castUpdate.castParams != null) {
            castPlaybackCoordinator.sendCastTuningParams(castUpdate.castParams)
        }
        // Mirror applyLocalTuning's auto-save: cast tuning edits never reach the local
        // engine, so without this they would vanish on disconnect.
        val savedAudioMode = castCommitAudioMode(
            wireValue = audioModeWireValue,
            intensity = audioModeIntensity,
            savedParams = readSavedTuningParams(),
            receiverAudioModes = currentState.playback.castSupportedAudioModes,
            receiverWireValue = currentState.playback.castAudioModeWireValue
        )
        commitTuningParams(
            TuningParamsCodec.buildSavedTuningParams(
                tuning = castUpdate.nextTuning,
                audioModeWireValue = savedAudioMode.wireValue,
                audioModeIntensity = savedAudioMode.intensity
            )
        )
        castPlaybackCoordinator.requestCastStatus()
    }

    private suspend fun applyLocalTuning(
        token: Int,
        threshold: Int?,
        minProb: Double,
        maxProb: Double,
        ramp: Double,
        highlightAnchorBranch: Boolean,
        justBackwards: Boolean,
        minJumpDistancePercent: Int,
        removeSequentialBranches: Boolean,
        audioMode: JukeboxAudioMode,
        audioModeIntensity: Int
    ): Boolean {
        // The caller's preference writes before this call can suspend while the track changes.
        if (!engineGate.isCurrent(token)) return false
        val rebuilt = engineGate.run {
            val current = engine.getConfig()
            val nextConfig = current.copy(
                currentThreshold = threshold ?: 0,
                minRandomBranchChance = minProb,
                maxRandomBranchChance = maxProb,
                randomBranchChanceDelta = ramp,
                justBackwards = justBackwards,
                removeSequentialBranches = removeSequentialBranches
            ).withMinimumJumpDistancePercent(minJumpDistancePercent)
            engine.updateConfig(nextConfig)
            engine.rebuildGraph()
            RebuiltGraph(engine.getVisualizationData(), playbackCoordinator.readEngineTuning())
        } ?: return false
        // Every write for this track happens here, before the first suspension.
        updateState {
            it.copy(
                playback = it.playback.copy(vizData = rebuilt.vizData),
                tuning = it.tuning.copy(highlightAnchorBranch = highlightAnchorBranch)
            )
        }
        playbackCoordinator.syncTuningState(rebuilt.engineTuning)
        // Playback state receives the audio mode only after applyTuning returns, so the
        // saved params take the mode being applied rather than the one it replaces.
        commitTuningParams(
            TuningParamsCodec.buildSavedTuningParams(
                tuning = rebuilt.engineTuning,
                audioModeWireValue = audioMode.wireValue,
                audioModeIntensity = audioModeIntensity
            )
        )
        preferences.setHighlightAnchorBranch(highlightAnchorBranch)
        return engineGate.isCurrent(token)
    }

    private suspend fun resetCastBranchTuningDefaults() {
        val currentState = getState()
        castPlaybackCoordinator.sendCastTuningParams(
            buildCastTuningResetParams(
                randomBranchDeltaPercentScale = randomBranchDeltaPercentScale,
                preservedAudioModeWireValue = currentState.playback.castAudioModeWireValue,
                preservedAudioModeIntensity = currentState.playback.castAudioModeIntensity
            )
        )
        // Mirror resetLocalTuningDefaults: the branch portion of the auto-saved tuning is
        // discarded, but the audio mode survives a branch-only reset.
        val savedAudioMode = castCommitAudioMode(
            wireValue = currentState.playback.castAudioModeWireValue,
            intensity = currentState.playback.castAudioModeIntensity,
            savedParams = readSavedTuningParams(),
            receiverAudioModes = currentState.playback.castSupportedAudioModes
        )
        commitTuningParams(
            TuningParamsCodec.buildSavedTuningParams(
                tuning = TuningState(),
                audioModeWireValue = savedAudioMode.wireValue,
                audioModeIntensity = savedAudioMode.intensity
            )
        )
        castPlaybackCoordinator.requestCastStatus()
    }

    private suspend fun resetLocalTuningDefaults() {
        val preservedHighlight = getState().tuning.highlightAnchorBranch
        val preservedUpcomingHighlight = getState().tuning.highlightUpcomingJump
        val rebuilt = engineGate.run {
            engine.clearDeletedEdges()
            engine.updateConfig(DEFAULT_JUKEBOX_CONFIG)
            engine.rebuildGraph()
            RebuiltGraph(engine.getVisualizationData(), playbackCoordinator.readEngineTuning())
        } ?: return
        updateState {
            it.copy(
                playback = it.playback.copy(vizData = rebuilt.vizData),
                tuning = TuningState(
                    highlightAnchorBranch = preservedHighlight,
                    highlightUpcomingJump = preservedUpcomingHighlight
                )
            )
        }
        playbackCoordinator.syncTuningState(rebuilt.engineTuning)
        // Engine is back at defaults, so this saves only the local audio mode in state at this
        // moment on main (or clears the saved tuning when the mode is off).
        val playback = getState().playback
        commitTuningParams(
            TuningParamsCodec.buildSavedTuningParams(
                tuning = rebuilt.engineTuning,
                audioModeWireValue = playback.jukeboxAudioMode.wireValue,
                audioModeIntensity = playback.jukeboxAudioModeIntensity
            )
        )
    }
}
