package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorDisplayTest {

    @Test
    fun formatUsesSoundCloudFetchFailureForDownloadUnavailable() {
        val message = ErrorDisplay.format(
            raw = "Error: ERROR: Unable to download video data.",
            errorCode = "download_unavailable",
            sourceProvider = "soundcloud"
        )

        assertEquals(UiText.Res(R.string.errors_source_fetch_failed, "SoundCloud"), message)
    }

    @Test
    fun formatUsesBandcampFetchFailureForGenericRequestFailure() {
        val message = ErrorDisplay.format(
            raw = "Request failed (503)",
            sourceProvider = "bandcamp"
        )

        assertEquals(UiText.Res(R.string.errors_source_fetch_failed, "Bandcamp"), message)
    }

    @Test
    fun formatPreservesNoBeatsMessageWithoutPrefix() {
        val message = ErrorDisplay.format(
            raw = "ERROR: No beats or downbeats were detected in this track."
        )

        assertEquals(UiText.Raw("No beats or downbeats were detected in this track."), message)
    }

    @Test
    fun formatMapsTrackTooLongCodeToAppTextWithTheServerLimit() {
        val message = ErrorDisplay.format(
            raw = "Error: Sorry, the max track length for this server is 20 minutes.",
            errorCode = "track_too_long",
            sourceProvider = "youtube"
        )

        assertEquals(UiText.Res(R.string.error_search_max_track_length, "20"), message)
        assertEquals(
            UiText.Res(R.string.error_track_too_long),
            ErrorDisplay.format(
                raw = "ERROR: This track exceeds the server length limit.",
                errorCode = "track_too_long"
            )
        )
    }

    @Test
    fun castKeepsSenderTextForUnknownCodesAndMapsKnownOnes() {
        assertEquals(UiText.Raw("Failed to apply tuning"), ErrorDisplay.cast("Failed to apply tuning", null))
        assertEquals(
            UiText.Plural(R.plurals.cast_track_too_long_minutes, 7),
            ErrorDisplay.cast(
                "Sorry, tracks longer than 7 minutes cannot be cast due to Chromecast memory limitations.",
                "cast_track_too_long"
            )
        )
        assertEquals(
            UiText.Res(R.string.cast_device_unsupported),
            ErrorDisplay.cast(
                "Sorry, this Chromecast device does not meet minimum memory requirements.",
                "cast_device_unsupported"
            )
        )
        // The receiver already turned a fetch failure into "<Source> fetch failed."; that text stays.
        assertEquals(
            UiText.Raw("SoundCloud fetch failed."),
            ErrorDisplay.cast("SoundCloud fetch failed.", "download_unavailable")
        )
    }

    @Test
    fun formatUsesBlockedMessageForYoutubeUnreachable() {
        val failure = ErrorDisplay.describe(
            raw = "ERROR: Unable to reach YouTube",
            errorCode = "youtube_unreachable",
            sourceProvider = "youtube"
        )

        assertEquals(ErrorDisplay.YOUTUBE_BLOCKED, failure.message)
        assertTrue(failure.retryBlocked)
    }

    @Test
    fun formatUsesBlockedMessageForYoutubeUnreachableWithoutProvider() {
        val failure = ErrorDisplay.describe(
            raw = "ERROR: Unable to reach YouTube",
            errorCode = "youtube_unreachable"
        )

        assertEquals(ErrorDisplay.YOUTUBE_BLOCKED, failure.message)
        assertTrue(failure.retryBlocked)
    }

    @Test
    fun formatUsesSourceFetchFailureForYoutubeUnreachableOnOtherProvider() {
        val failure = ErrorDisplay.describe(
            raw = "ERROR: Unable to reach YouTube",
            errorCode = "youtube_unreachable",
            sourceProvider = "soundcloud"
        )

        assertEquals(UiText.Res(R.string.errors_source_fetch_failed, "SoundCloud"), failure.message)
        assertFalse(failure.retryBlocked)
    }

    @Test
    fun formatUsesFallbackForYoutubeUnreachableOnUnlabelledProvider() {
        val failure = ErrorDisplay.describe(
            raw = "ERROR: Unable to reach YouTube",
            errorCode = "youtube_unreachable",
            sourceProvider = "upload"
        )

        assertEquals(ErrorDisplay.LOADING_FAILED, failure.message)
        assertFalse(failure.retryBlocked)
    }

    @Test
    fun formatKeepsYoutubeFetchFailureForYoutubeUnavailable() {
        val message = ErrorDisplay.format(
            raw = "ERROR: This video is not available on YouTube.",
            errorCode = "youtube_unavailable",
            sourceProvider = "youtube"
        )

        assertEquals(UiText.Res(R.string.errors_source_fetch_failed, "YouTube"), message)
    }

    @Test
    fun formatDoesNotInferBlockFromErrorTextAlone() {
        val message = ErrorDisplay.format(
            raw = "ERROR: Unable to reach YouTube",
            sourceProvider = "youtube"
        )

        assertEquals(UiText.Res(R.string.errors_source_fetch_failed, "YouTube"), message)
        assertFalse(
            ErrorDisplay.describe(
                raw = "YouTube is temporarily blocking this server. Please try again later.",
                sourceProvider = "youtube"
            ).retryBlocked
        )
    }

    @Test
    fun inferProviderRecognizesSupportedInputs() {
        assertEquals("youtube", ErrorDisplay.inferProviderFromUrl("dQw4w9WgXcQ"))
        assertEquals(
            "youtube",
            ErrorDisplay.inferProviderFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        )
        assertEquals(
            "youtube",
            ErrorDisplay.inferProviderFromUrl("https://youtu.be/dQw4w9WgXcQ")
        )
        assertEquals(
            "soundcloud",
            ErrorDisplay.inferProviderFromUrl("https://soundcloud.com/artist/track")
        )
        assertEquals(
            "bandcamp",
            ErrorDisplay.inferProviderFromUrl("https://artist.bandcamp.com/track/song")
        )
        assertNull(ErrorDisplay.inferProviderFromUrl("https://example.com/track/song"))
    }
}
