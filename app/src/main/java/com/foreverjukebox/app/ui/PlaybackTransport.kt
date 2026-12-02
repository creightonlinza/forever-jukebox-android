package com.foreverjukebox.app.ui

import com.foreverjukebox.app.engine.VisualizationData
import com.foreverjukebox.app.playback.PlaybackController

internal interface TransportStopControls {
    fun stopJukeboxPlayback()
    fun stopAutocanonizerPlayback()
    fun stopWubMachinePlayback()
    fun stopExternalPlayback()
}

private class PlaybackControllerStopControls(
    private val controller: PlaybackController
) : TransportStopControls {
    override fun stopJukeboxPlayback() {
        controller.stopPlayback()
    }

    override fun stopAutocanonizerPlayback() {
        controller.autocanonizer.stop()
    }

    override fun stopWubMachinePlayback() {
        controller.wubMachine.stop()
    }

    override fun stopExternalPlayback() {
        controller.stopExternalPlayback()
    }
}

internal interface AutocanonizerTransportControls {
    fun requestAudioFocus(): Boolean
    fun resetVisualization()
    fun startAtIndex(index: Int): Boolean
    fun startExternalPlayback(resetTimers: Boolean)
}

private class PlaybackControllerAutocanonizerControls(
    private val controller: PlaybackController
) : AutocanonizerTransportControls {
    override fun requestAudioFocus(): Boolean {
        return controller.requestAudioFocusForLocalPlayback()
    }

    override fun resetVisualization() {
        controller.autocanonizer.resetVisualization()
    }

    override fun startAtIndex(index: Int): Boolean {
        return controller.autocanonizer.startAtIndex(index)
    }

    override fun startExternalPlayback(resetTimers: Boolean) {
        controller.startExternalPlayback(resetTimers = resetTimers)
    }
}

internal interface JukeboxBeatSelectControls {
    fun seekToBeat(index: Int, data: VisualizationData?): Boolean
    fun isPlaying(): Boolean
    fun startAtBeat(index: Int, data: VisualizationData?): Boolean
}

private class PlaybackControllerJukeboxBeatSelectControls(
    private val controller: PlaybackController
) : JukeboxBeatSelectControls {
    override fun seekToBeat(index: Int, data: VisualizationData?): Boolean {
        return controller.seekToBeat(index, data)
    }

    override fun isPlaying(): Boolean = controller.isPlaying()

    override fun startAtBeat(index: Int, data: VisualizationData?): Boolean {
        return controller.startAtBeat(index, data)
    }
}

internal data class JukeboxBeatSelectResult(
    val success: Boolean,
    val startedPlayback: Boolean
)

internal fun stopAllPlaybackTransports(controls: TransportStopControls) {
    controls.stopJukeboxPlayback()
    controls.stopAutocanonizerPlayback()
    controls.stopWubMachinePlayback()
    controls.stopExternalPlayback()
}

internal fun stopAllPlaybackTransports(controller: PlaybackController) {
    stopAllPlaybackTransports(PlaybackControllerStopControls(controller))
}

internal enum class AutocanonizerStartResult {
    Started,

    /** Another app holds audio focus; the autocanonizer itself is able to play. */
    NoAudioFocus,
    NotReady
}

internal fun startAutocanonizerTransport(
    controls: AutocanonizerTransportControls,
    index: Int,
    resetTimers: Boolean
): AutocanonizerStartResult {
    if (!controls.requestAudioFocus()) {
        return AutocanonizerStartResult.NoAudioFocus
    }
    controls.resetVisualization()
    val started = controls.startAtIndex(index)
    if (!started) {
        return AutocanonizerStartResult.NotReady
    }
    controls.startExternalPlayback(resetTimers = resetTimers)
    return AutocanonizerStartResult.Started
}

internal fun startAutocanonizerTransport(
    controller: PlaybackController,
    index: Int,
    resetTimers: Boolean
): AutocanonizerStartResult {
    return startAutocanonizerTransport(
        controls = PlaybackControllerAutocanonizerControls(controller),
        index = index,
        resetTimers = resetTimers
    )
}

internal fun seekOrStartJukeboxAtBeat(
    controls: JukeboxBeatSelectControls,
    index: Int,
    data: VisualizationData?
): JukeboxBeatSelectResult {
    if (controls.isPlaying()) {
        return JukeboxBeatSelectResult(
            success = controls.seekToBeat(index, data),
            startedPlayback = false
        )
    }
    val started = controls.startAtBeat(index, data)
    return JukeboxBeatSelectResult(success = started, startedPlayback = started)
}

internal fun seekOrStartJukeboxAtBeat(
    controller: PlaybackController,
    index: Int,
    data: VisualizationData?
): JukeboxBeatSelectResult {
    return seekOrStartJukeboxAtBeat(
        controls = PlaybackControllerJukeboxBeatSelectControls(controller),
        index = index,
        data = data
    )
}
