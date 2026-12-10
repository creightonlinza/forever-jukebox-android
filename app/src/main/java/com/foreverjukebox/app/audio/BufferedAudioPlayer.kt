package com.foreverjukebox.app.audio

import android.content.Context
import android.net.Uri
import com.foreverjukebox.app.engine.JumpEvent
import com.foreverjukebox.app.engine.JukeboxPlayer
import com.foreverjukebox.app.ui.AudioModeIntensity
import com.foreverjukebox.app.ui.JukeboxAudioMode
import com.foreverjukebox.app.wubmachine.WubRenderRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Offline instances never open an audio stream; they are pumped through
 * [renderOffline] to produce PCM for export while sharing the same native
 * DSP pipeline as live playback.
 */
class BufferedAudioPlayer(private val offline: Boolean = false) : JukeboxPlayer, SpectrumTap {
    private var sampleRate = 44100
    private var channelCount = 2
    // Guards the native handle across release and clone: cloneAudioFrom reads
    // another player's handle from a worker thread, so a concurrent
    // load/clear/release must not delete that native player mid-copy.
    private val nativeHandleLock = Any()
    private var nativeHandle: Long = 0
    private var durationSeconds: Double? = null
    private var jukeboxAudioMode = JukeboxAudioMode.Off
    private var jukeboxAudioModeIntensity = AudioModeIntensity.DEFAULT
    private var duckingActive = false
    private var spectrumTapHolders = 0
    private var cowbellSamplesLoaded = false
    private val cowbellSampleIndexByName = NativeCowbellOverlayController.requiredSampleNames()
        .withIndex()
        .associate { (index, sampleName) -> sampleName to index }

    suspend fun loadFile(
        file: File,
        onProgress: ((Int) -> Unit)? = null
    ) {
        durationSeconds = null
        releaseNativePlayer()
        val decoded = withContext(Dispatchers.IO) {
            decodePcm(
                onProgress = onProgress,
                configureDataSource = { extractor -> extractor.setDataSource(file.absolutePath) },
                isAborted = { !isActive }
            )
        }
        sampleRate = decoded.sampleRate
        channelCount = decoded.channelCount
        durationSeconds = decoded.durationSeconds
        ensureNativePlayer()
        nativeLoadPcm(nativeHandle, decoded.data, decoded.dataLength)
    }

    suspend fun loadUri(
        context: Context,
        uri: Uri,
        onProgress: ((Int) -> Unit)? = null
    ) {
        durationSeconds = null
        releaseNativePlayer()
        val decoded = withContext(Dispatchers.IO) {
            decodePcm(
                onProgress = onProgress,
                configureDataSource = { extractor ->
                    extractor.setDataSource(context, uri, emptyMap())
                },
                isAborted = { !isActive }
            )
        }
        sampleRate = decoded.sampleRate
        channelCount = decoded.channelCount
        durationSeconds = decoded.durationSeconds
        ensureNativePlayer()
        nativeLoadPcm(nativeHandle, decoded.data, decoded.dataLength)
    }

    fun release() {
        releaseNativePlayer()
    }

    fun clear() {
        releaseNativePlayer()
        durationSeconds = null
    }

    fun setGain(gain: Double) {
        if (nativeHandle == 0L) return
        nativeSetGain(nativeHandle, gain.coerceIn(0.0, 1.0).toFloat())
    }

    fun setDucking(active: Boolean) {
        duckingActive = active
        if (nativeHandle == 0L) return
        nativeSetDucking(nativeHandle, active)
    }

    fun setJukeboxAudioMode(
        mode: JukeboxAudioMode,
        intensity: Int = AudioModeIntensity.DEFAULT
    ) {
        jukeboxAudioMode = mode
        jukeboxAudioModeIntensity =
            if (mode.supportsIntensity) AudioModeIntensity.clamp(intensity)
            else AudioModeIntensity.DEFAULT
        if (nativeHandle == 0L) return
        nativeSetJukeboxAudioMode(nativeHandle, mode.nativeModeCode, jukeboxAudioModeIntensity)
    }

    fun getJukeboxAudioMode(): JukeboxAudioMode = jukeboxAudioMode

    // The tap calls hold the handle lock: a track load releases the native player off the main thread.
    override fun acquireSpectrumTap() {
        synchronized(nativeHandleLock) {
            spectrumTapHolders += 1
            if (spectrumTapHolders == 1) updateSpectrumTap()
        }
    }

    override fun releaseSpectrumTap() {
        synchronized(nativeHandleLock) {
            spectrumTapHolders -= 1
            if (spectrumTapHolders == 0) updateSpectrumTap()
        }
    }

    override fun readSpectrumTap(out: FloatArray): Boolean {
        return synchronized(nativeHandleLock) {
            nativeHandle != 0L && nativeReadSpectrumTap(nativeHandle, out)
        }
    }

    private fun updateSpectrumTap() {
        if (nativeHandle != 0L) nativeSetSpectrumTapEnabled(nativeHandle, spectrumTapHolders > 0)
    }

    override fun getPlaybackRate(): Double {
        if (nativeHandle == 0L) {
            return AudioModeIntensity.scaleRate(
                jukeboxAudioMode.playbackRate,
                jukeboxAudioModeIntensity
            )
        }
        return nativeGetPlaybackRate(nativeHandle)
    }

    fun cloneAudioFrom(other: BufferedAudioPlayer): Boolean {
        // Holding the source's handle lock keeps its native player alive for
        // the whole copy; a concurrent load/clear on the source blocks in
        // releaseNativePlayer until the clone completes.
        synchronized(other.nativeHandleLock) {
            if (!other.hasAudio()) return false
            sampleRate = other.sampleRate
            channelCount = other.channelCount
            durationSeconds = other.durationSeconds
            jukeboxAudioMode = other.jukeboxAudioMode
            jukeboxAudioModeIntensity = other.jukeboxAudioModeIntensity
            duckingActive = other.duckingActive
            releaseNativePlayer()
            ensureNativePlayer()
            return nativeCloneAudioFrom(nativeHandle, other.nativeHandle)
        }
    }

    /** Frames of loaded audio, or 0 without a native player. */
    fun getFrameCount(): Int {
        if (nativeHandle == 0L) return 0
        return nativeGetFrameCount(nativeHandle)
    }

    /** Peak magnitude of the first channel per bin across the loaded audio; empty without audio. */
    fun computePeaks(bins: Int): FloatArray {
        if (nativeHandle == 0L || bins <= 0) return FloatArray(0)
        return nativeComputePeaks(nativeHandle, bins) ?: FloatArray(0)
    }

    /**
     * Wraps playback from [endSeconds] back to [startSeconds] while [enabled]. Cleared by every
     * audio load, so set it after the buffer it applies to is in place.
     */
    fun setLoopRegion(startSeconds: Double, endSeconds: Double, enabled: Boolean) {
        if (nativeHandle == 0L) return
        nativeSetLoopRegion(nativeHandle, startSeconds, endSeconds, enabled)
    }

    /**
     * Starts a Wub Machine render over a snapshot of this player's audio. [buildRequest] receives
     * the sample rate and frame count of exactly the audio being snapshotted, so the plan's slices
     * cannot be laid out against a track that a concurrent load replaced. The job keeps the
     * samples alive, so this player may load other audio meanwhile. Null when nothing is loaded
     * or the request is malformed.
     */
    fun beginWubRender(buildRequest: (sampleRate: Int, sourceFrames: Int) -> WubRenderRequest): WubRenderJob? {
        val handle = synchronized(nativeHandleLock) {
            if (nativeHandle == 0L) return null
            val request = buildRequest(sampleRate, nativeGetFrameCount(nativeHandle))
            if (request.sampleRate != sampleRate) return null
            val parts = request.parts
            val sliceFields = IntArray(parts.sumOf { it.slices.size } * WUB_SLICE_FIELD_COUNT)
            var offset = 0
            parts.forEach { part ->
                part.slices.forEach { slice ->
                    sliceFields[offset] = slice.startFrame
                    sliceFields[offset + 1] = slice.stopFrame
                    sliceFields[offset + 2] = slice.targetFrames
                    offset += WUB_SLICE_FIELD_COUNT
                }
            }
            nativeBeginWubRender(
                nativeHandle,
                request.partFrames,
                request.sampleNames.size,
                IntArray(parts.size) { parts[it].slices.size },
                IntArray(parts.size) { parts[it].sliceGroup },
                FloatArray(parts.size) { parts[it].mix.toFloat() },
                IntArray(parts.size) { parts[it].sampleIndices.size },
                parts.flatMap { it.sampleIndices }.toIntArray(),
                sliceFields
            )
        }
        if (handle == 0L) return null
        return WubRenderJob(handle, sampleRate)
    }

    /**
     * A Wub Machine render in flight. Feed every sample the request names with [addSample],
     * [run] it off the main thread, then [installInto] a player or [discard] it; one of the two
     * must be called exactly once.
     */
    inner class WubRenderJob internal constructor(
        private var handle: Long,
        val sampleRate: Int
    ) {
        fun addSample(index: Int, pcm: ByteArray, length: Int, sampleRate: Int, channelCount: Int): Boolean {
            if (handle == 0L) return false
            return nativeAddWubSample(handle, index, pcm, length, sampleRate, channelCount)
        }

        /** Blocks for the whole render; [onProgress] returning false cancels it. */
        fun run(onProgress: (completed: Int, total: Int) -> Boolean): Boolean {
            if (handle == 0L) return false
            return nativeRunWubRender(
                handle,
                object : WubProgressCallback {
                    override fun onWubProgress(completed: Int, total: Int): Boolean {
                        return onProgress(completed, total)
                    }
                }
            )
        }

        /**
         * Replaces [target]'s audio with the rendered stereo remix at the source sample rate.
         * False, with the target left empty, when the render did not finish.
         */
        fun installInto(target: BufferedAudioPlayer): Boolean {
            val job = handle
            if (job == 0L) return false
            handle = 0L
            synchronized(target.nativeHandleLock) {
                target.releaseNativePlayer()
                target.durationSeconds = null
                target.sampleRate = sampleRate
                target.channelCount = WUB_CHANNEL_COUNT
                target.ensureNativePlayer()
                val installed = target.nativeHandle != 0L &&
                    nativeFinishWubRender(target.nativeHandle, job)
                if (!installed) {
                    if (target.nativeHandle == 0L) nativeFinishWubRender(0L, job)
                    target.releaseNativePlayer()
                    return false
                }
                target.durationSeconds =
                    nativeGetFrameCount(target.nativeHandle).toDouble() / sampleRate
                return true
            }
        }

        /** Frees the job without installing anything. */
        fun discard() {
            val job = handle
            if (job == 0L) return
            handle = 0L
            nativeFinishWubRender(0L, job)
        }
    }

    /** True once a swung copy of the loaded audio is installed. */
    fun hasSwingAudio(): Boolean {
        return nativeHandle != 0L && nativeHasSwingBuffer(nativeHandle)
    }

    /**
     * Renders a swung copy of the loaded audio and installs it for the Swing
     * audio mode. Blocks for the whole render, so call it off the main thread.
     * [onProgress] receives completed and total half-beats; returning false
     * cancels. Returns false when cancelled, when the render fails, or when the
     * player's audio was replaced or released before the render finished.
     */
    fun renderSwing(
        beats: List<SwingBeat>,
        swingAmount: Double = DEFAULT_SWING_AMOUNT,
        onProgress: (completed: Int, total: Int) -> Boolean
    ): Boolean {
        // The job owns the samples it reads, so the handle lock is only held
        // to start and to finish; a track load is never blocked on a render.
        val job = synchronized(nativeHandleLock) {
            if (nativeHandle == 0L) return false
            val segments = swingFrameSegments(
                beats = beats,
                sampleRate = sampleRate,
                sourceFrames = nativeGetFrameCount(nativeHandle),
                swingAmount = swingAmount
            )
            val fields = IntArray(segments.size * SWING_SEGMENT_FIELD_COUNT)
            segments.forEachIndexed { index, segment ->
                val offset = index * SWING_SEGMENT_FIELD_COUNT
                fields[offset] = segment.inputStartFrame
                fields[offset + 1] = segment.inputFrameCount
                fields[offset + 2] = segment.outputStartFrame
                fields[offset + 3] = segment.outputFrameCount
            }
            nativeBeginSwingRender(nativeHandle, fields)
        }
        if (job == 0L) return false
        var installed = false
        try {
            nativeRunSwingRender(
                job,
                object : SwingProgressCallback {
                    override fun onSwingProgress(completed: Int, total: Int): Boolean {
                        return onProgress(completed, total)
                    }
                }
            )
        } finally {
            // Always finish: it frees the job even when nothing is installed.
            installed = synchronized(nativeHandleLock) {
                nativeFinishSwingRender(nativeHandle, job)
            }
        }
        return installed
    }

    override fun play() {
        if (offline) return
        if (nativeHandle != 0L) {
            nativePlay(nativeHandle)
        }
    }

    override fun pause() {
        if (nativeHandle != 0L) {
            nativePause(nativeHandle)
        }
    }

    override fun stop() {
        if (nativeHandle != 0L) {
            nativeStop(nativeHandle)
        }
    }

    override fun seek(time: Double) {
        if (nativeHandle != 0L) {
            nativeSeek(nativeHandle, time)
        }
    }

    override fun scheduleJump(targetTime: Double, sourceStartTime: Double): Boolean {
        if (nativeHandle == 0L) return false
        return nativeScheduleJump(nativeHandle, targetTime, sourceStartTime)
    }

    override fun cancelScheduledJump() {
        if (nativeHandle != 0L) {
            nativeCancelScheduledJump(nativeHandle)
        }
    }

    override fun setAnchorJump(targetTime: Double, sourceStartTime: Double): Boolean {
        if (nativeHandle == 0L) return false
        return nativeSetAnchorJump(nativeHandle, targetTime, sourceStartTime)
    }

    override fun clearAnchorJump() {
        if (nativeHandle != 0L) {
            nativeClearAnchorJump(nativeHandle)
        }
    }

    override fun consumeJumpEvent(): JumpEvent? {
        if (nativeHandle == 0L) return null
        val event = DoubleArray(JUMP_EVENT_FIELD_COUNT)
        return if (nativeConsumeJumpEvent(nativeHandle, event)) {
            JumpEvent(sourceStartTime = event[0], targetTime = event[1])
        } else {
            null
        }
    }

    override fun getCurrentTime(): Double {
        if (nativeHandle == 0L) return 0.0
        return nativeGetCurrentTime(nativeHandle)
    }

    override fun getAudioTime(): Double {
        if (nativeHandle == 0L) return 0.0
        return nativeGetAudioTime(nativeHandle)
    }

    override fun isPlaying(): Boolean {
        return nativeHandle != 0L && nativeIsPlaying(nativeHandle)
    }

    /** Reason the most recent [play] left the stream stopped, or null if it started. */
    fun describeLastStartFailure(): String? {
        if (nativeHandle == 0L) return null
        return nativeGetLastStartFailure(nativeHandle)?.takeIf { it.isNotBlank() }
    }

    fun hasAudio(): Boolean {
        return nativeHandle != 0L && nativeHasAudio(nativeHandle) && durationSeconds != null
    }

    override fun getSampleRate(): Int = sampleRate

    fun getChannelCount(): Int = channelCount

    /**
     * Renders up to [frames] frames of interleaved 16-bit PCM into [buffer],
     * returning the frame count actually rendered. Offline instances only.
     */
    fun renderOffline(buffer: ShortArray, frames: Int): Int {
        check(offline) { "renderOffline requires an offline player" }
        if (nativeHandle == 0L) return 0
        return nativeRenderOffline(nativeHandle, buffer, frames)
    }

    fun getDurationSeconds(): Double? {
        return durationSeconds
    }

    fun preloadCowbellSamples(context: Context, sampleNames: List<String>) {
        if (cowbellSamplesLoaded) return
        if (durationSeconds == null) return
        ensureNativePlayer()
        if (nativeHandle == 0L) return
        var loadedCount = 0
        for (sampleName in sampleNames) {
            val sampleIndex = cowbellSampleIndexByName[sampleName] ?: continue
            val wav = runCatching {
                context.assets.open("cowbell/sounds/$sampleName").use { input ->
                    parsePcmWav(input.readBytes())
                }
            }.getOrNull() ?: continue
            nativeLoadCowbellSample(
                nativeHandle,
                sampleIndex,
                wav.data,
                wav.sampleRate,
                wav.channelCount
            )
            loadedCount += 1
        }
        cowbellSamplesLoaded = loadedCount == sampleNames.size
    }

    fun scheduleCowbellHit(
        sampleName: String,
        targetTimeSeconds: Double,
        leftVolume: Float,
        rightVolume: Float
    ) {
        if (nativeHandle == 0L || !cowbellSamplesLoaded) return
        val sampleIndex = cowbellSampleIndexByName[sampleName] ?: return
        nativeScheduleCowbellHit(
            nativeHandle,
            sampleIndex,
            targetTimeSeconds,
            leftVolume.coerceAtLeast(0.0f),
            rightVolume.coerceAtLeast(0.0f)
        )
    }

    fun cancelCowbellHits() {
        if (nativeHandle != 0L) {
            nativeCancelCowbellHits(nativeHandle)
        }
    }

    fun cancelPendingCowbellHits() {
        if (nativeHandle != 0L) {
            nativeCancelPendingCowbellHits(nativeHandle)
        }
    }

    private fun ensureNativePlayer() {
        if (nativeHandle != 0L) return
        nativeHandle = if (offline) {
            nativeCreateOfflinePlayer(sampleRate, channelCount)
        } else {
            nativeCreatePlayer(sampleRate, channelCount)
        }
        if (nativeHandle != 0L) {
            nativeSetJukeboxAudioMode(
                nativeHandle,
                jukeboxAudioMode.nativeModeCode,
                jukeboxAudioModeIntensity
            )
            nativeSetDucking(nativeHandle, duckingActive)
            synchronized(nativeHandleLock) { updateSpectrumTap() }
        }
    }

    private fun releaseNativePlayer() {
        synchronized(nativeHandleLock) {
            if (nativeHandle == 0L) return
            nativeRelease(nativeHandle)
            nativeHandle = 0L
            cowbellSamplesLoaded = false
        }
    }

    private fun parsePcmWav(bytes: ByteArray): DecodedPcm {
        require(bytes.size >= WAV_HEADER_MIN_BYTES) { "Invalid WAV" }
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") { "Invalid WAV RIFF header" }
        require(String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "Invalid WAV WAVE header" }
        var offset = 12
        var sampleRate: Int? = null
        var channelCount: Int? = null
        var data: ByteArray? = null
        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = littleEndianInt(bytes, offset + 4)
            val chunkDataOffset = offset + 8
            if (chunkDataOffset + chunkSize > bytes.size) break
            when (chunkId) {
                "fmt " -> {
                    val audioFormat = littleEndianShort(bytes, chunkDataOffset).toInt()
                    val channels = littleEndianShort(bytes, chunkDataOffset + 2).toInt()
                    val rate = littleEndianInt(bytes, chunkDataOffset + 4)
                    val bitsPerSample = littleEndianShort(bytes, chunkDataOffset + 14).toInt()
                    require(audioFormat == PCM_WAV_FORMAT) { "Unsupported WAV format" }
                    require(bitsPerSample == PCM_WAV_BITS_PER_SAMPLE) { "Unsupported WAV depth" }
                    sampleRate = rate
                    channelCount = channels
                }
                "data" -> {
                    data = bytes.copyOfRange(chunkDataOffset, chunkDataOffset + chunkSize)
                }
            }
            offset = chunkDataOffset + chunkSize + (chunkSize % 2)
        }
        val resolvedData = requireNotNull(data) { "Missing WAV data" }
        return DecodedPcm(
            data = resolvedData,
            dataLength = resolvedData.size,
            sampleRate = requireNotNull(sampleRate) { "Missing WAV format" },
            channelCount = requireNotNull(channelCount) { "Missing WAV channels" },
            durationSeconds = 0.0
        )
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int {
        return ByteBuffer.wrap(bytes, offset, Int.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .int
    }

    private fun littleEndianShort(bytes: ByteArray, offset: Int): Short {
        return ByteBuffer.wrap(bytes, offset, Short.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .short
    }

    private external fun nativeCreatePlayer(sampleRate: Int, channelCount: Int): Long
    private external fun nativeCreateOfflinePlayer(sampleRate: Int, channelCount: Int): Long
    private external fun nativeRenderOffline(handle: Long, buffer: ShortArray, frames: Int): Int
    private external fun nativeLoadPcm(handle: Long, data: ByteArray, length: Int)
    private external fun nativePlay(handle: Long)
    private external fun nativePause(handle: Long)
    private external fun nativeStop(handle: Long)
    private external fun nativeSeek(handle: Long, timeSeconds: Double)
    private external fun nativeScheduleJump(handle: Long, targetTime: Double, audioStart: Double): Boolean
    private external fun nativeCancelScheduledJump(handle: Long)
    private external fun nativeSetAnchorJump(handle: Long, targetTime: Double, audioStart: Double): Boolean
    private external fun nativeClearAnchorJump(handle: Long)
    private external fun nativeConsumeJumpEvent(handle: Long, event: DoubleArray): Boolean
    private external fun nativeGetCurrentTime(handle: Long): Double
    private external fun nativeGetAudioTime(handle: Long): Double
    private external fun nativeIsPlaying(handle: Long): Boolean
    private external fun nativeGetLastStartFailure(handle: Long): String?
    private external fun nativeHasAudio(handle: Long): Boolean
    private external fun nativeSetGain(handle: Long, gain: Float)
    private external fun nativeSetDucking(handle: Long, active: Boolean)
    private external fun nativeSetSpectrumTapEnabled(handle: Long, enabled: Boolean)
    private external fun nativeReadSpectrumTap(handle: Long, out: FloatArray): Boolean
    private external fun nativeSetJukeboxAudioMode(handle: Long, mode: Int, intensity: Int)
    private external fun nativeGetPlaybackRate(handle: Long): Double
    private external fun nativeCloneAudioFrom(handle: Long, sourceHandle: Long): Boolean
    private external fun nativeLoadCowbellSample(
        handle: Long,
        sampleIndex: Int,
        data: ByteArray,
        sampleRate: Int,
        channelCount: Int
    )
    private external fun nativeScheduleCowbellHit(
        handle: Long,
        sampleIndex: Int,
        targetTimeSeconds: Double,
        leftVolume: Float,
        rightVolume: Float
    )
    private external fun nativeCancelCowbellHits(handle: Long)
    private external fun nativeCancelPendingCowbellHits(handle: Long)
    private external fun nativeRelease(handle: Long)
    private external fun nativeGetFrameCount(handle: Long): Int
    private external fun nativeHasSwingBuffer(handle: Long): Boolean
    private external fun nativeBeginSwingRender(handle: Long, segments: IntArray): Long
    private external fun nativeRunSwingRender(job: Long, callback: SwingProgressCallback): Boolean
    private external fun nativeFinishSwingRender(handle: Long, job: Long): Boolean
    private external fun nativeComputePeaks(handle: Long, bins: Int): FloatArray?
    private external fun nativeSetLoopRegion(
        handle: Long,
        startSeconds: Double,
        endSeconds: Double,
        enabled: Boolean
    )
    private external fun nativeBeginWubRender(
        handle: Long,
        partFrames: Int,
        sampleCount: Int,
        partSliceCounts: IntArray,
        partSliceGroups: IntArray,
        partMix: FloatArray,
        partSampleCounts: IntArray,
        partSamples: IntArray,
        slices: IntArray
    ): Long
    private external fun nativeAddWubSample(
        job: Long,
        index: Int,
        data: ByteArray,
        length: Int,
        sampleRate: Int,
        channelCount: Int
    ): Boolean
    private external fun nativeRunWubRender(job: Long, callback: WubProgressCallback): Boolean
    private external fun nativeFinishWubRender(handle: Long, job: Long): Boolean

    /** Called from native code by method name; returning false cancels the render. */
    interface SwingProgressCallback {
        fun onSwingProgress(completed: Int, total: Int): Boolean
    }

    /** Called from native code by method name; returning false cancels the render. */
    interface WubProgressCallback {
        fun onWubProgress(completed: Int, total: Int): Boolean
    }

    companion object {
        private const val JUMP_EVENT_FIELD_COUNT = 2
        private const val SWING_SEGMENT_FIELD_COUNT = 4
        private const val WUB_SLICE_FIELD_COUNT = 3
        private const val WUB_CHANNEL_COUNT = 2
        private const val WAV_HEADER_MIN_BYTES = 44
        private const val PCM_WAV_FORMAT = 1
        private const val PCM_WAV_BITS_PER_SAMPLE = 16

        init {
            System.loadLibrary("fj_oboe")
        }
    }
}
