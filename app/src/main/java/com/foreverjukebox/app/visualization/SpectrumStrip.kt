package com.foreverjukebox.app.visualization

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedIconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.foreverjukebox.app.R
import com.foreverjukebox.app.audio.SpectrumAnalyzer
import com.foreverjukebox.app.audio.SpectrumTap
import com.foreverjukebox.app.ui.LocalThemeTokens
import com.foreverjukebox.app.ui.SmallButtonHeight
import com.foreverjukebox.app.ui.SurfaceShape
import com.foreverjukebox.app.ui.pillButtonBorder
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MIN_FREQ_HZ = 30.0
private const val MAX_FREQ_HZ = 16000.0
private const val BAR_FILL = 0.7f
private const val BAR_OPACITY = 0.5f
// One bar per BAR_SLOT_DP of width, clamped to the bar range.
private const val BAR_SLOT_DP = 16f
private const val MIN_BARS = 24
private const val MAX_BARS = 64
// Analyser smoothing and release are per drawn frame, tuned for the 30 fps cap.
private const val SMOOTHING = 0.65f
// Exponent on the 0..1 bar level; above 1 it suppresses small bars.
private const val AMPLITUDE_CURVE = 1.4
private const val RELEASE_STEP = 0.07f
// Slightly under 1000/30 ms so frame jitter on a 60 Hz display does not drop to 20 fps.
private const val FRAME_INTERVAL_NANOS = 29_000_000L
// Time the loop keeps running after pause so the bars fall to zero.
private const val PAUSE_FADE_MS = 500L
private val MAX_STRIP_HEIGHT = 140.dp
private const val STRIP_SCREEN_FRACTION = 0.14f

/** Inclusive FFT bin range per bar, log-spaced from 30 Hz to 16 kHz; no bin is shared. */
internal fun buildBarBinRanges(barCount: Int, binCount: Int, sampleRate: Int): List<IntRange> {
    val nyquist = sampleRate / 2.0
    val ratio = min(MAX_FREQ_HZ, nyquist) / MIN_FREQ_HZ
    var prevEnd = -1
    return List(barCount) { i ->
        val hiFreq = MIN_FREQ_HZ * ratio.pow((i + 1).toDouble() / barCount)
        val hiBin = min(binCount - 1, max(0, (hiFreq / nyquist * binCount).roundToInt()))
        val start = min(binCount - 1, prevEnd + 1)
        val end = max(start, hiBin)
        prevEnd = end
        start..end
    }
}

internal fun barCountForWidth(widthDp: Float): Int =
    (widthDp / BAR_SLOT_DP).roundToInt().coerceIn(MIN_BARS, MAX_BARS)

// Bar height as a fraction of the strip for a 0..1 level.
private fun barHeightFraction(level: Float): Float = level.toDouble().pow(AMPLITUDE_CURVE).toFloat()

/** Per-bar levels with fast attack and slow release; rebuilt only when the bar layout changes. */
internal class SpectrumBarLevels {
    var levels = FloatArray(0)
        private set
    private var ranges: List<IntRange> = emptyList()
    private var rangesSampleRate = 0

    fun update(bytes: IntArray, barCount: Int, sampleRate: Int) {
        if (barCount != levels.size || sampleRate != rangesSampleRate) {
            rangesSampleRate = sampleRate
            ranges = buildBarBinRanges(barCount, bytes.size, sampleRate)
            levels = FloatArray(barCount)
        }
        for (i in levels.indices) {
            var peak = 0
            for (b in ranges[i]) peak = max(peak, bytes[b])
            val target = peak / SpectrumAnalyzer.BYTE_MAX
            levels[i] = if (target > levels[i]) target else max(target, levels[i] - RELEASE_STEP)
        }
    }

    fun clear() = levels.fill(0f)
}

// Reads the tap, analyses it and keeps the bar levels the strip draws.
private class SpectrumFrames(private val tap: SpectrumTap) {
    private val analyzer = SpectrumAnalyzer(smoothing = SMOOTHING)
    val bars = SpectrumBarLevels()
    var widthDp = 0f

    fun step(playing: Boolean) {
        if (!playing || !tap.readSpectrumTap(analyzer.samples)) analyzer.samples.fill(0f)
        analyzer.analyze()
        bars.update(analyzer.bytes, barCountForWidth(widthDp), tap.getSampleRate())
    }

    fun reset() {
        analyzer.reset()
        bars.clear()
    }
}

// Rechecked on each lifecycle change, so a system animation setting applies on return to the app.
@Composable
private fun rememberAnimatorsEnabled(): Boolean {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return remember(lifecycleState) { ValueAnimator.areAnimatorsEnabled() }
}

// True while playing and for PAUSE_FADE_MS after a pause.
@Composable
private fun rememberPlayingWithFade(playing: Boolean): Boolean {
    var fading by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        if (playing) {
            fading = true
        } else {
            delay(PAUSE_FADE_MS)
            fading = false
        }
    }
    return playing || fading
}

/**
 * Spectrum bars along the bottom of the jukebox viz; draw it before the viz so it sits behind.
 * Holds the tap only while running and the screen is started; nothing while [enabled] is false.
 */
@Composable
fun SpectrumStrip(tap: SpectrumTap?, enabled: Boolean, playing: Boolean, modifier: Modifier = Modifier) {
    if (tap == null || !enabled || !rememberAnimatorsEnabled()) return
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = rememberPlayingWithFade(playing) && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val latestPlaying by rememberUpdatedState(playing)
    val frames = remember(tap) { SpectrumFrames(tap) }
    // Reassigned with the same array each frame; the policy makes every write redraw.
    var levels by remember(frames) { mutableStateOf(frames.bars.levels, neverEqualPolicy()) }
    val density = LocalDensity.current.density
    val accent = LocalThemeTokens.current.accent
    val height = min(MAX_STRIP_HEIGHT, (LocalConfiguration.current.screenHeightDp * STRIP_SCREEN_FRACTION).dp)

    LaunchedEffect(frames, active) {
        if (!active) {
            frames.reset()
            levels = frames.bars.levels
            return@LaunchedEffect
        }
        tap.acquireSpectrumTap()
        try {
            var lastDraw = 0L
            while (true) {
                withFrameNanos { now ->
                    if (lastDraw == 0L || now - lastDraw >= FRAME_INTERVAL_NANOS) {
                        lastDraw = now
                        frames.step(latestPlaying)
                        levels = frames.bars.levels
                    }
                }
            }
        } finally {
            tap.releaseSpectrumTap()
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { frames.widthDp = it.width / density }
    ) {
        if (levels.isEmpty()) return@Canvas
        val slot = size.width / levels.size
        val barWidth = max(1f, slot * BAR_FILL)
        for (i in levels.indices) {
            val barHeight = min(size.height, barHeightFraction(levels[i]) * size.height)
            if (barHeight < 1f) continue
            drawRect(
                color = accent,
                topLeft = Offset(i * slot + (slot - barWidth) / 2f, size.height - barHeight),
                size = Size(barWidth, barHeight),
                alpha = BAR_OPACITY
            )
        }
    }
}

/**
 * Spectrum on/off beside the visualization picker. With [hideWithoutAnimations] it is hidden while
 * system animations are off; the cast receiver draws the bars whatever this device's setting.
 */
@Composable
fun SpectrumToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = SmallButtonHeight,
    hideWithoutAnimations: Boolean = true
) {
    if (hideWithoutAnimations && !rememberAnimatorsEnabled()) return
    val tokens = LocalThemeTokens.current
    OutlinedIconToggleButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        shape = SurfaceShape,
        border = pillButtonBorder(),
        colors = IconButtonDefaults.outlinedIconToggleButtonColors(
            containerColor = tokens.panelSurface,
            contentColor = tokens.muted,
            checkedContainerColor = tokens.panelSurface,
            checkedContentColor = tokens.onBackground
        ),
        modifier = modifier.size(size)
    ) {
        Icon(
            imageVector = if (checked) Icons.Filled.Equalizer else Icons.Outlined.Equalizer,
            contentDescription = stringResource(R.string.playback_spectrum_bars),
            modifier = Modifier.size(20.dp)
        )
    }
}
