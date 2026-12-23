package com.foreverjukebox.app.ui

import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.playback.PlaybackSessionSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the transport-retry contract end to end at the policy layer:
 *
 * 1. Visibility — [resolvePlaybackSessionSnapshot] (the UiState entry point the
 *    coordinator syncs through) must keep a retryable failure on screen as
 *    [PlaybackSessionSurface.LoadFailed]. Any failure with a retryable track id
 *    resolves to LoadFailed, never Hidden — including when the track is still
 *    fully loaded in memory. Tearing the notification down strands the user:
 *    a stopped foreground service cannot be restarted from the background.
 * 2. Press behavior — [transportRetryPressAction] decides what the button does,
 *    independently of visibility: resume the in-memory track when it is still
 *    playable, otherwise reload via the retry flow.
 *
 * These are separate rules on purpose. Gating visibility on loaded-track state
 * (or any press-behavior concern) is the drift this test exists to reject.
 *
 * One precedence exception: audibly running playback outranks the failed surface,
 * because the failed surface has no pause — the transport must keep
 * controlling audio that is actually playing.
 */
class TransportRetryPolicyTest {

    // In server mode a retryable failure keeps the failed notification; builds
    // without server mode have no retry flow, so the session hides instead.
    private val expectedRetryableFailure =
        if (BuildConfig.SERVER_MODE_AVAILABLE) {
            PlaybackSessionSurface.LoadFailed
        } else {
            PlaybackSessionSurface.Hidden
        }

    private fun serverState(playback: PlaybackState) = UiState(
        appMode = AppMode.Server,
        playback = playback
    )

    @Test
    fun loadFailureWithJobIdKeepsFailedNotification() {
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = ErrorDisplay.LOADING_FAILED,
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
            )
        )

        assertEquals(expectedRetryableFailure, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun playbackFailureWithLoadedTrackKeepsFailedNotification() {
        // The track is still fully loaded, so the press will resume from memory —
        // but that is the press's concern. The notification must stay up either
        // way; resolving to Hidden here makes the transport button unreachable.
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = UiText.Raw("Playback failed."),
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2",
                audioLoaded = true,
                analysisLoaded = true
            )
        )

        assertEquals(expectedRetryableFailure, resolvePlaybackSessionSnapshot(state).surface)
        assertEquals(
            TransportRetryPressAction.ResumePlayback,
            transportRetryPressAction(state.playback)
        )
    }

    @Test
    fun pausedFailedTrackKeepsFailedNotification() {
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = UiText.Raw("Playback failed."),
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2",
                audioLoaded = true,
                analysisLoaded = true,
                isPaused = true
            )
        )

        // Without server mode there is no retry flow, and the paused loaded track
        // falls through to its normal paused notification instead.
        val expected = if (BuildConfig.SERVER_MODE_AVAILABLE) {
            PlaybackSessionSurface.LoadFailed
        } else {
            PlaybackSessionSurface.Local
        }
        assertEquals(expected, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun youtubeOnlyFailureBeforeJobAssignedKeepsFailedNotification() {
        // A load can fail before the server assigns a job id (e.g. the initial
        // lookup request never lands). The YouTube source id is enough to retry
        // with, so the notification must survive.
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = UiText.Raw("Network error."),
                lastYouTubeId = "dQw4w9WgXcQ"
            )
        )

        assertEquals(expectedRetryableFailure, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun playlistSkipLoadFailureKeepsFailedNotificationAndRetriesOnPress() {
        // Skipping to the next playlist track resets loaded audio/analysis before
        // the new load; when that load fails the button must stay up and a press
        // must run the retry flow (nothing is left in memory to resume).
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = ErrorDisplay.LOADING_FAILED,
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2",
                audioLoaded = false,
                analysisLoaded = false
            )
        )

        assertEquals(expectedRetryableFailure, resolvePlaybackSessionSnapshot(state).surface)
        assertEquals(
            TransportRetryPressAction.RetryLoad,
            transportRetryPressAction(state.playback)
        )
    }

    @Test
    fun runningTrackWithSurfacedErrorKeepsPlayingTransport() {
        // An error surfaced without stopping playback must not swap the notification
        // to the failed surface: that surface ignores Pause/Stop, so a headset pause
        // would be dropped while audio keeps playing, and its Retry press would pause
        // the running track. The failed surface takes over once playback stops.
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = UiText.Raw("Autocanonizer not ready."),
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2",
                audioLoaded = true,
                analysisLoaded = true,
                isRunning = true
            )
        )

        assertEquals(PlaybackSessionSurface.Local, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun unparseableIdsDoNotAdvertiseRetry() {
        // A retry id the load pipeline cannot parse would make the retry press a
        // silent no-op, stranding the failed notification — so such states hide it
        // instead of advertising a dead-end button.
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = ErrorDisplay.LOADING_FAILED,
                lastYouTubeId = "not a parseable id"
            )
        )

        assertEquals(PlaybackSessionSurface.Hidden, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun failureWithNoRetryableIdHidesNotification() {
        val state = serverState(
            PlaybackState(analysisErrorMessage = ErrorDisplay.LOADING_FAILED)
        )

        assertEquals(PlaybackSessionSurface.Hidden, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun localModeFailureHidesNotification() {
        // Local analysis has no server retry flow, so its failures never keep a
        // failed notification.
        val state = UiState(
            appMode = AppMode.Local,
            playback = PlaybackState(
                analysisErrorMessage = UiText.Raw("Local analysis failed."),
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
            )
        )

        assertEquals(PlaybackSessionSurface.Hidden, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun retryInFlightShowsLoadingNotFailed() {
        // Once a retry press restarts the load, the loading notification takes
        // over from the failed one on the same live service — even if the error
        // message is still set while the new load spins up.
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = ErrorDisplay.LOADING_FAILED,
                analysisInFlight = true,
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
            )
        )

        assertTrue(
            resolvePlaybackSessionSnapshot(state).surface is PlaybackSessionSurface.Loading
        )
    }

    @Test
    fun retryBlockedFailureHidesInAppRetryButKeepsFailedNotification() {
        val state = serverState(
            PlaybackState(
                analysisErrorMessage = ErrorDisplay.YOUTUBE_BLOCKED,
                analysisErrorRetryBlocked = true,
                lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
            )
        )

        assertEquals(false, shouldOfferInAppLoadRetry(state))
        assertEquals(expectedRetryableFailure, resolvePlaybackSessionSnapshot(state).surface)
    }

    @Test
    fun otherFailuresOfferInAppRetryInServerModeOnly() {
        val playback = PlaybackState(
            analysisErrorMessage = UiText.Raw("YouTube fetch failed."),
            lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
        )

        assertEquals(true, shouldOfferInAppLoadRetry(serverState(playback)))
        assertEquals(
            false,
            shouldOfferInAppLoadRetry(UiState(appMode = AppMode.Local, playback = playback))
        )
    }

    @Test
    fun pressResumesOnlyWhenAudioAndAnalysisAreLoaded() {
        val playable = PlaybackState(
            analysisErrorMessage = UiText.Raw("Playback failed."),
            audioLoaded = true,
            analysisLoaded = true
        )

        assertEquals(
            TransportRetryPressAction.ResumePlayback,
            transportRetryPressAction(playable)
        )
        assertEquals(
            TransportRetryPressAction.RetryLoad,
            transportRetryPressAction(playable.copy(audioLoaded = false))
        )
        assertEquals(
            TransportRetryPressAction.RetryLoad,
            transportRetryPressAction(playable.copy(analysisLoaded = false))
        )
        assertEquals(
            TransportRetryPressAction.RetryLoad,
            transportRetryPressAction(playable.copy(isCasting = true))
        )
    }

    @Test
    fun retryResetHoldsTheLoadingLockSoTheRetryLoadMustBypassIt() {
        // retryFailedLoad resets with the load kept visible before it starts the load.
        // The reset state already counts as loading, so a load that honors the lock
        // would return at once and leave the track stuck on "Fetching audio".
        val failed = PlaybackState(
            analysisErrorMessage = ErrorDisplay.LOADING_FAILED,
            lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
        )
        assertNotNull(failedLoadRetryRequest(failed, null) { null })
        assertFalse(shouldBlockPlaybackChangeWhileLoading(failed))

        val reset = failed.resetForNewTrack(keepLoadVisible = true)

        assertTrue(shouldBlockPlaybackChangeWhileLoading(reset))
    }
}
