package com.foreverjukebox.app.ui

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
}
