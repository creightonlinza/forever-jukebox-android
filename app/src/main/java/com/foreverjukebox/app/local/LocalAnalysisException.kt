package com.foreverjukebox.app.local

class UnsupportedAudioFormatException(message: String) : Exception(message)

/**
 * Raised when a track cannot be analyzed because holding it (and the
 * downstream resampled/analysis buffers) in memory would exceed the app's
 * heap budget. Used as the guard before and during decoding, and as the
 * domain wrapper for an [OutOfMemoryError] that escapes mid-pipeline.
 */
class AudioTooLargeException(
    message: String,
    // Set when the track is too long for the device: the approximate longest length it can analyze.
    val maxMinutes: Int? = null
) : Exception(message)

class NativeLocalAnalysisNotReadyException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
