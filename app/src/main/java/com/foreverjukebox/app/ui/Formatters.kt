package com.foreverjukebox.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.floor
import kotlin.math.round

// The locale's percent form: "10%" in English, "10 %" with a no-break space in German and French.
fun formatPercent(percent: Int, locale: Locale): String =
    NumberFormat.getPercentInstance(locale).format(percent / 100.0)

// The configuration locale follows the in-app language and recomposes on a change.
@Composable
@ReadOnlyComposable
fun formatPercent(percent: Int): String = formatPercent(percent, LocalConfiguration.current.locales[0])

// Megabytes with at most one decimal in the locale's number format: "20 MB", "2.5 MB", or "2.5MB" with "".
fun formatMegabytes(bytes: Long, unitSeparator: String = " "): String {
    val mb = bytes.coerceAtLeast(0).toDouble() / (1024.0 * 1024.0)
    // Rounded in Double so a size beyond Int range keeps its magnitude instead of saturating.
    val rounded = round(mb * 10.0) / 10.0
    return if (rounded % 1.0 == 0.0) {
        "${rounded.toLong()}${unitSeparator}MB"
    } else {
        String.format(Locale.getDefault(Locale.Category.FORMAT), "%.1f${unitSeparator}MB", rounded)
    }
}

// Locale number format: a decimal comma where the language uses one, at most 2 decimals.
fun formatMinutes(value: Double): String =
    NumberFormat.getInstance().apply { maximumFractionDigits = 2 }.format(value)

fun formatDuration(seconds: Double): String {
    val totalSeconds = seconds.toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, secs)
}

fun formatTrackDuration(seconds: Double?): String {
    if (seconds == null || !seconds.isFinite() || seconds < 0) {
        return "-"
    }

    val totalSeconds = seconds.toLong()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, secs)
    } else {
        "%d:%02d".format(minutes, secs)
    }
}

fun formatCursorTime(seconds: Double): String {
    val total = if (seconds.isFinite()) {
        floor(seconds).toLong().coerceAtLeast(0)
    } else {
        0L
    }

    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}
