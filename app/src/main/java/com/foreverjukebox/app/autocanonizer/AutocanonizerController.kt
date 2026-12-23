package com.foreverjukebox.app.autocanonizer

import com.foreverjukebox.app.engine.normalizeAnalysis
import com.foreverjukebox.app.playback.ExternalTransport
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

class AutocanonizerController(
    private val player: AutocanonizerPlayer,
    private val scope: CoroutineScope
) : ExternalTransport {
    companion object {
        const val PRIMARY_TILE_COLOR_HEX = AUTOCANONIZER_MAIN_COLOR_HEX
        const val OTHER_TILE_COLOR_HEX = AUTOCANONIZER_OTHER_COLOR_HEX
    }

    private var data: AutocanonizerData? = null
    private var running = false
    private var paused = false
    private var tickJob: Job? = null
    private var secondaryOnly = false
    private var secondaryIndex = 0
    private var finishOutSong = false
    private var currentIndex = -1
    private var forcedOtherIndex: Int? = null
    private var beatsPlayed = 0
    // The tick loop writes off the main thread while the UI reads and resets, so
    // each write atomically publishes a new immutable map.
    private val tileColorOverrides = AtomicReference<Map<Int, String>>(emptyMap())

    private var onBeat: ((
        index: Int,
        beat: AutocanonizerBeat,
        forcedOtherIndex: Int?,
        cursorTimes: AutocanonizerCursorTimes
    ) -> Unit)? = null
    private var onEnded: (() -> Unit)? = null

    fun setOnBeat(
        handler: ((
            index: Int,
            beat: AutocanonizerBeat,
            forcedOtherIndex: Int?,
            cursorTimes: AutocanonizerCursorTimes
        ) -> Unit)?
    ) {
        onBeat = handler
    }

    fun setOnEnded(handler: (() -> Unit)?) {
        onEnded = handler
    }

    fun setFinishOutSong(enabled: Boolean) {
        finishOutSong = enabled
    }

    fun setDucking(active: Boolean) {
        player.setDucking(active)
    }

    fun setAnalysis(raw: JsonElement, durationOverride: Double? = null): AutocanonizerData? {
        val analysis = normalizeAnalysis(raw)
        val canonizerData = buildAutocanonizerData(analysis, durationOverride)
        data = canonizerData
        resetVisualization()
        return canonizerData
    }

    fun setData(value: AutocanonizerData?) {
        data = value
        resetVisualization()
    }

    fun syncAudioFromMain(): Boolean {
        return player.syncAudioFromMain()
    }

    fun clearSyncedAudio() {
        player.clearSyncedAudio()
    }

    fun isReady(): Boolean {
        val beats = data?.beats
        return !beats.isNullOrEmpty() && player.isReady()
    }

    fun getData(): AutocanonizerData? = data

    /** The canon as it plays from the top with the current finish-out setting; null without beats. */
    fun planRender(): CanonizerRenderPlan? = data?.let { planCanonizerRender(it.beats, finishOutSong) }

    fun getForcedOtherIndex(): Int? = forcedOtherIndex

    fun getTileColorOverrides(): Map<Int, String> = tileColorOverrides.get()

    override fun isRunning(): Boolean = running

    override fun isPaused(): Boolean = paused

    fun reset() {
        stop()
        clearSyncedAudio()
        data = null
        resetVisualization()
    }

    fun resetVisualization() {
        currentIndex = -1
        forcedOtherIndex = null
        beatsPlayed = 0
        tileColorOverrides.set(emptyMap())
    }

    fun start(): Boolean {
        return startAtIndex(0)
    }

    fun startAtIndex(index: Int): Boolean {
        val beats = data?.beats ?: return false
        if (beats.isEmpty() || !player.isReady()) {
            return false
        }
        stop()
        running = true
        paused = false
        secondaryOnly = false
        secondaryIndex = 0
        forcedOtherIndex = null
        beatsPlayed = 0
        currentIndex = index.coerceIn(0, beats.lastIndex)
        player.reset()
        tickJob = scope.launch {
            runMainLoop()
        }
        return true
    }

    override fun pause() {
        if (!running) {
            return
        }
        tickJob?.cancel()
        tickJob = null
        running = false
        paused = true
        player.pause()
    }

    override fun resume(): Boolean {
        if (!paused) {
            return false
        }
        val beats = data?.beats ?: return false
        if (beats.isEmpty() || !player.isReady()) {
            paused = false
            return false
        }
        running = true
        paused = false
        player.resume()
        tickJob = scope.launch {
            if (secondaryOnly) {
                runSecondaryLoop()
            } else {
                runMainLoop()
            }
        }
        return true
    }

    override fun stop() {
        tickJob?.cancel()
        tickJob = null
        running = false
        paused = false
        secondaryOnly = false
        forcedOtherIndex = null
        player.stop()
    }

    fun release() {
        stop()
        player.release()
    }

    private suspend fun runMainLoop() {
        val beats = data?.beats
        if (beats.isNullOrEmpty()) {
            completeNaturally()
            return
        }

        while (running && !secondaryOnly) {
            if (currentIndex !in beats.indices) {
                completeNaturally()
                return
            }
            val beat = beats[currentIndex]
            val isFinal = currentIndex == beats.lastIndex
            val delaySeconds = player.playBeat(beat, beats)
            forcedOtherIndex = null
            beatsPlayed += 1
            applyTileOverride(currentIndex, PRIMARY_TILE_COLOR_HEX)
            applyTileOverride(beat.otherIndex, OTHER_TILE_COLOR_HEX)
            onBeat?.invoke(
                currentIndex,
                beat,
                null,
                AutocanonizerCursorTimes(
                    mainSeconds = beat.start,
                    otherSeconds = beats[beat.otherIndex].start
                )
            )

            if (isFinal) {
                if (finishOutSong) {
                    secondaryOnly = true
                    secondaryIndex = beat.otherIndex
                    player.stopMain()
                    runSecondaryLoop()
                    return
                }
                currentIndex = 0
            } else {
                currentIndex += 1
            }
            delay(delaySeconds.toDelayMillis())
        }
    }

    private suspend fun runSecondaryLoop() {
        val beats = data?.beats
        if (beats.isNullOrEmpty()) {
            completeNaturally()
            return
        }

        while (running && secondaryOnly) {
            if (secondaryIndex !in beats.indices) {
                completeNaturally()
                return
            }
            val beat = beats[secondaryIndex]
            val delaySeconds = player.playOtherOnly(beat, beats)
            currentIndex = secondaryIndex
            forcedOtherIndex = secondaryIndex
            beatsPlayed += 1
            applyTileOverride(secondaryIndex, OTHER_TILE_COLOR_HEX)
            onBeat?.invoke(
                secondaryIndex,
                beat,
                secondaryIndex,
                AutocanonizerCursorTimes(
                    mainSeconds = beats.last().start,
                    otherSeconds = beat.start
                )
            )
            secondaryIndex += 1
            delay(delaySeconds.toDelayMillis())
        }
    }

    private fun completeNaturally() {
        running = false
        paused = false
        secondaryOnly = false
        forcedOtherIndex = null
        player.stop()
        onEnded?.invoke()
    }

    private fun applyTileOverride(index: Int, colorHex: String) {
        val beats = data?.beats ?: return
        if (index !in beats.indices) {
            return
        }
        tileColorOverrides.updateAndGet { current ->
            if (current[index] == colorHex) current else current + (index to colorHex)
        }
    }
}

private fun Double.toDelayMillis(): Long {
    return (this * 1000.0).coerceAtLeast(0.0).toLong()
}
