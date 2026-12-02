package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import java.net.URI

/**
 * A load failure as shown to the user. [retryBlocked] marks failures an immediate
 * retry cannot fix, so surfaces that offer a retry can withhold it.
 */
data class LoadFailure(val message: UiText, val retryBlocked: Boolean = false)

object ErrorDisplay {
    val LOADING_FAILED: UiText = UiText.Res(R.string.status_loading_failed)
    val YOUTUBE_BLOCKED: UiText = UiText.Res(R.string.errors_youtube_blocked)

    // Reported while YouTube bot-checks the server: every YouTube download fails
    // until the block lifts, so retrying immediately cannot succeed.
    private const val YOUTUBE_BLOCKED_CODE = "youtube_unreachable"
    private const val YOUTUBE_PROVIDER = "youtube"

    private val fetchFailureCodes = setOf(
        "download_unavailable",
        "youtube_unavailable",
        "youtube_unreachable"
    )

    private val sourceLabels = mapOf(
        "youtube" to "YouTube",
        "soundcloud" to "SoundCloud",
        "bandcamp" to "Bandcamp"
    )

    // Server, relay and receiver codes whose English text does not depend on the source provider.
    private val codeMessages = mapOf(
        "no_beats_detected" to R.string.error_no_beats_detected,
        "engine_error" to R.string.error_analysis_engine,
        "youtube_age_restricted" to R.string.error_youtube_age_restricted,
        "youtube_live" to R.string.error_youtube_live,
        "analysis_missing" to R.string.error_analysis_missing,
        CAST_TRACK_DURATION_UNKNOWN_ERROR_CODE to R.string.cast_track_duration_unknown,
        "cast_analysis_invalid" to R.string.cast_analysis_invalid,
        "cast_device_unsupported" to R.string.cast_device_unsupported,
        CAST_CONTENT_NOT_FOUND_ERROR_CODE to R.string.cast_content_not_found
    )

    // The receiver turns these into "<Source> fetch failed." when it knows the source; only server text maps them.
    private val unlabelledFetchMessages = mapOf(
        "youtube_unavailable" to R.string.error_youtube_unavailable,
        "download_unavailable" to R.string.error_download_unavailable
    )

    private const val SERVER_TRACK_TOO_LONG_CODE = "track_too_long"
    internal const val CAST_TRACK_TOO_LONG_ERROR_CODE = "cast_track_too_long"
    internal const val CAST_TRACK_DURATION_UNKNOWN_ERROR_CODE = "cast_track_duration_unknown"
    internal const val CAST_CONTENT_NOT_FOUND_ERROR_CODE = "cast_content_not_found"

    private val whitespaceRegex = Regex("\\s+")
    private val youtubeIdRegex = Regex("^[A-Za-z0-9_-]{11}$")

    // The track-too-long texts carry the limit only in their English wording, for example "7 minutes".
    private val minutesRegex = Regex("(\\d+(?:\\.\\d+)?) minutes")

    /** A cast receiver status or relay rejection: a known [errorCode] shows app text, any other the sender's. */
    fun cast(raw: String?, errorCode: String?, fallback: UiText = LOADING_FAILED): UiText {
        val message = cleanText(raw)
        return codeMessage(message, normalizedCode(errorCode))
            ?: if (message.isBlank()) fallback else UiText.Raw(message)
    }

    private fun normalizedCode(errorCode: String?): String? = errorCode?.trim()?.lowercase()

    private fun codeMessage(message: String, code: String?): UiText? {
        val minutes = minutesRegex.find(message)?.groupValues?.get(1)
        return when (code) {
            null -> null
            SERVER_TRACK_TOO_LONG_CODE -> minutes?.let { text ->
                UiText.Res(R.string.error_search_max_track_length, text.toDoubleOrNull()?.let(::formatMinutes) ?: text)
            } ?: UiText.Res(R.string.error_track_too_long)
            CAST_TRACK_TOO_LONG_ERROR_CODE -> minutes?.toIntOrNull()
                ?.let { UiText.Plural(R.plurals.cast_track_too_long_minutes, it) }
                ?: UiText.Res(R.string.cast_track_too_long)
            else -> codeMessages[code]?.let { UiText.Res(it) }
        }
    }

    private fun cleanText(raw: String?): String {
        var message = raw.orEmpty().replace(whitespaceRegex, " ").trim()
        while (message.startsWith("Error:", ignoreCase = true)) {
            message = message.substringAfter(":").trim()
        }
        return message
    }

    fun format(
        raw: String?,
        errorCode: String? = null,
        sourceProvider: String? = null,
        fallback: UiText = LOADING_FAILED
    ): UiText = describe(raw, errorCode, sourceProvider, fallback).message

    /** [format], plus whether the failure is one an immediate retry cannot fix. */
    fun describe(
        raw: String?,
        errorCode: String? = null,
        sourceProvider: String? = null,
        fallback: UiText = LOADING_FAILED
    ): LoadFailure {
        val message = cleanText(raw)
        val code = normalizedCode(errorCode)
        val provider = sourceProvider?.trim()?.lowercase()
        val label = sourceLabels[provider]

        // The backend assigns the code from the error text without checking the
        // provider, so the blocked message only applies to YouTube or unknown sources.
        if (code == YOUTUBE_BLOCKED_CODE) {
            return when {
                provider.isNullOrEmpty() || provider == YOUTUBE_PROVIDER ->
                    LoadFailure(YOUTUBE_BLOCKED, retryBlocked = true)
                label != null -> LoadFailure(sourceFetchFailed(label))
                // The backend text names YouTube, which is wrong for any other source.
                else -> LoadFailure(fallback)
            }
        }

        if (label != null && isFetchFailure(message, code)) {
            return LoadFailure(sourceFetchFailed(label))
        }

        val known = codeMessage(message, code) ?: unlabelledFetchMessages[code]?.let { UiText.Res(it) }
        return LoadFailure(known ?: if (message.isBlank()) fallback else UiText.Raw(message))
    }

    private fun sourceFetchFailed(label: String): UiText = UiText.Res(R.string.errors_source_fetch_failed, label)

    fun inferProviderFromUrl(raw: String): String? {
        val value = raw.trim()
        if (youtubeIdRegex.matches(value)) return "youtube"

        val host = runCatching {
            URI(value).host
                ?.removePrefix("www.")
                ?.lowercase()
        }.getOrNull()

        return when {
            host == "youtu.be" || host?.endsWith("youtube.com") == true -> "youtube"
            host?.endsWith("soundcloud.com") == true -> "soundcloud"
            host?.endsWith("bandcamp.com") == true -> "bandcamp"
            else -> null
        }
    }

    private fun isFetchFailure(message: String, code: String?): Boolean {
        if (code in fetchFailureCodes) return true

        val normalized = message.lowercase()
        return normalized == "unable to download video data." ||
            normalized == "this video is not available on youtube." ||
            normalized == "unable to reach youtube" ||
            normalized == "something went wrong. please try again or report an issue on github." ||
            normalized.startsWith("request failed (")
    }
}
