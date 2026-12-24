package com.foreverjukebox.app.ui

import com.foreverjukebox.app.playback.PlaybackController

internal data class ModeTransportPlan(
    val stopAllTransports: Boolean,
    val stopAutocanonizerWhileIdle: Boolean,
    val stopWubMachineWhileIdle: Boolean,
    val invokeOnStopped: Boolean,
    val clearAutocanonizerAudio: Boolean
)

// The autocanonizer's second copy of the audio is dropped whenever the mode moves on; the
// Wub Machine keeps its remix so returning to the mode needs no second render.
internal fun resolveModeTransportPlan(
    previousMode: PlaybackMode,
    targetMode: PlaybackMode,
    isRunning: Boolean
): ModeTransportPlan {
    val clearAutocanonizerAudio =
        previousMode == PlaybackMode.Autocanonizer && targetMode != PlaybackMode.Autocanonizer
    if (isRunning) {
        return ModeTransportPlan(
            stopAllTransports = true,
            stopAutocanonizerWhileIdle = false,
            stopWubMachineWhileIdle = false,
            invokeOnStopped = true,
            clearAutocanonizerAudio = clearAutocanonizerAudio
        )
    }
    return ModeTransportPlan(
        stopAllTransports = false,
        stopAutocanonizerWhileIdle = previousMode == PlaybackMode.Autocanonizer,
        stopWubMachineWhileIdle = previousMode == PlaybackMode.WubMachine,
        invokeOnStopped = false,
        clearAutocanonizerAudio = clearAutocanonizerAudio
    )
}

internal fun stopTransportForModeChange(
    controller: PlaybackController,
    previousMode: PlaybackMode,
    targetMode: PlaybackMode,
    isRunning: Boolean,
    onStopped: (() -> Unit)? = null
): ModeTransportPlan {
    val plan = resolveModeTransportPlan(previousMode, targetMode, isRunning)
    // A start parked on a delayed focus grant belongs to the mode being left.
    if (previousMode != targetMode) controller.cancelPendingFocusStart()
    if (plan.stopAllTransports) {
        stopAllPlaybackTransports(controller)
        if (plan.invokeOnStopped) {
            onStopped?.invoke()
        }
        return plan
    }

    if (plan.stopAutocanonizerWhileIdle) {
        controller.autocanonizer.stop()
        controller.stopExternalPlayback()
    }
    if (plan.stopWubMachineWhileIdle) {
        controller.wubMachine.stop()
        controller.stopExternalPlayback()
    }
    return plan
}

// The audio mode fields stay: they hold the user's jukebox setting, which autocanonizer mode ignores.
internal fun playbackStateAfterPlayModeApplied(
    playback: PlaybackState,
    mode: PlaybackMode
): PlaybackState {
    return playback.copy(
        playMode = mode,
        selectedEdgeId = null,
        hasDisplayTitle = !playback.trackTitle.isNullOrBlank()
    )
}

internal fun playbackStateAfterModeChange(
    playback: PlaybackState,
    preserveTransportState: Boolean
): PlaybackState {
    // A failed render is retried on the way back into Wub Machine rather than leaving the
    // mode with nothing to show.
    if (preserveTransportState) {
        return playback.copy(
            autocanonizer = playback.autocanonizer.withResetCursorTimes(),
            wubRenderFailed = false,
            wubMachine = playback.wubMachine.copy(positionSeconds = 0.0)
        )
    }
    return playback.copy(
        isRunning = false,
        isPaused = false,
        beatsPlayed = 0,
        currentBeatIndex = -1,
        beatVisits = emptyList(),
        canonizerOtherIndex = null,
        lastJumpFromIndex = null,
        jumpLine = null,
        upcomingJump = null,
        autocanonizer = playback.autocanonizer.withResetCursorTimes(),
        wubRenderFailed = false,
        wubMachine = playback.wubMachine.copy(positionSeconds = 0.0)
    )
}
