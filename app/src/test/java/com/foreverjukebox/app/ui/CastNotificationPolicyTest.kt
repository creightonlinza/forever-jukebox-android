package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastNotificationPolicyTest {

    @Test
    fun castNotificationHiddenWhenNotCasting() {
        val playback = PlaybackState(isRunning = true, trackTitle = "Song")
        assertFalse(playback.shouldShowCastNotification())
    }

    @Test
    fun castNotificationShownWhenCastingAndRunning() {
        val playback = PlaybackState(isCasting = true, isRunning = true)
        assertTrue(playback.shouldShowCastNotification())
    }

    @Test
    fun castNotificationShownForPausedTrack() {
        val playback = PlaybackState(
            isCasting = true,
            isRunning = false,
            lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
        )
        assertTrue(playback.shouldShowCastNotification())
    }

    @Test
    fun castNotificationHiddenWhenCastingWithoutTrack() {
        val playback = PlaybackState(isCasting = true, isRunning = false)
        assertFalse(playback.shouldShowCastNotification())
    }

    @Test
    fun castNotificationTitleUsesTrackTitleFirst() {
        val playback = PlaybackState(
            isCasting = true,
            trackTitle = "Golden Song",
            hasDisplayTitle = true
        )
        assertEquals(UiText.Raw("Golden Song"), playback.castNotificationTitle())
    }

    @Test
    fun castNotificationTitleShowsUnknownForUntitledCastLoad() {
        val playback = PlaybackState(
            isCasting = true,
            hasDisplayTitle = true
        )
        assertEquals(UiText.Res(R.string.common_unknown), playback.castNotificationTitle())
    }
}
