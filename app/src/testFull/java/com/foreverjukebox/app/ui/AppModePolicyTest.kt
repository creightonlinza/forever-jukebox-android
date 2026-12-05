package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AppMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppModePolicyTest {

    @Test
    fun serverModeKeepsLegacyNavigation() {
        assertEquals(listOf(TabId.Top, TabId.Search, TabId.Play, TabId.Faq), tabsForMode(AppMode.Server))
        assertEquals(TabId.Top, defaultTabForMode(AppMode.Server))
        assertFalse(shouldShowAppModeGate(AppMode.Server))
        assertFalse(shouldShowBaseUrlPrompt(AppMode.Server, "https://jukebox.example.com"))
    }

    @Test
    fun firstLaunchShowsGateAndLocalIsDefault() {
        assertTrue(shouldShowAppModeGate(null))
        assertEquals(AppMode.Local, defaultOnboardingMode)

        assertFalse(shouldShowAppModeGate(AppMode.Local))
        assertFalse(shouldShowBaseUrlPrompt(AppMode.Local, ""))
        assertEquals(TabId.Input, defaultTabForMode(AppMode.Local))
    }

    @Test
    fun firstLaunchServerSelectionRequiresBaseUrl() {
        assertFalse(shouldShowAppModeGate(AppMode.Server))
        assertTrue(shouldShowBaseUrlPrompt(AppMode.Server, ""))
        assertTrue(shouldShowBaseUrlPrompt(AppMode.Server, "not-a-url"))
        assertFalse(shouldShowBaseUrlPrompt(AppMode.Server, "https://example.com"))
    }

    @Test
    fun switchingModesUpdatesAvailableScreens() {
        assertEquals(listOf(TabId.Top, TabId.Search, TabId.Play, TabId.Faq), tabsForMode(AppMode.Server))
        assertEquals(TabId.Input, coerceTabForMode(AppMode.Local, TabId.Search))
        assertEquals(listOf(TabId.Input, TabId.Play, TabId.Faq), tabsForMode(AppMode.Local))
        assertEquals(TabId.Top, coerceTabForMode(AppMode.Server, TabId.Input))
    }

    @Test
    fun localModeOnlyShowsInputListenFaq() {
        val localTabs = tabsForMode(AppMode.Local)
        assertEquals(listOf(TabId.Input, TabId.Play, TabId.Faq), localTabs)
        assertFalse(localTabs.contains(TabId.Top))
        assertFalse(localTabs.contains(TabId.Search))
    }

    @Test
    fun localAnalysisCancellationPolicyOnlyCancelsOnInputChange() {
        assertFalse(
            shouldCancelLocalAnalysisOnTabChange(
                mode = AppMode.Local,
                isLocalAnalysisRunning = true,
                targetTab = TabId.Faq
            )
        )
        assertFalse(
            shouldCancelLocalAnalysisOnTabChange(
                mode = AppMode.Local,
                isLocalAnalysisRunning = true,
                targetTab = TabId.Input
            )
        )
        assertTrue(
            shouldCancelLocalAnalysisOnInputChange(
                mode = AppMode.Local,
                isLocalAnalysisRunning = true
            )
        )
        assertFalse(
            shouldCancelLocalAnalysisOnInputChange(
                mode = AppMode.Local,
                isLocalAnalysisRunning = false
            )
        )
    }

    @Test
    fun listenActionsAreServerOnly() {
        assertTrue(shouldShowServerListenActions(AppMode.Server))
        assertFalse(shouldShowServerListenActions(AppMode.Local))
        assertFalse(shouldShowServerListenActions(null))
    }

    @Test
    fun deleteTrackActionRequiresServerModeAndCurrentJob() {
        val eligiblePlayback = PlaybackState(
            lastJobId = "job_123",
            deleteEligible = true
        )

        assertTrue(
            shouldShowDeleteTrackAction(
                mode = AppMode.Server,
                playback = eligiblePlayback,
                adminKey = ""
            )
        )
        assertFalse(
            shouldShowDeleteTrackAction(
                mode = AppMode.Local,
                playback = eligiblePlayback,
                adminKey = "admin-secret"
            )
        )
        assertFalse(
            shouldShowDeleteTrackAction(
                mode = AppMode.Server,
                playback = eligiblePlayback.copy(lastJobId = null),
                adminKey = "admin-secret"
            )
        )
    }

    @Test
    fun reportTrackActionShowsOnlyWhenDeleteActionIsHidden() {
        val playback = PlaybackState(lastJobId = "job_123", deleteEligible = false)

        assertTrue(shouldShowReportTrackAction(AppMode.Server, playback, adminKey = "", allowTrackReports = true))
        assertFalse(
            shouldShowReportTrackAction(
                AppMode.Server,
                playback.copy(deleteEligible = true),
                adminKey = "",
                allowTrackReports = true
            )
        )
        assertFalse(
            shouldShowReportTrackAction(AppMode.Server, playback, adminKey = "admin-secret", allowTrackReports = true)
        )
    }

    @Test
    fun reportTrackActionRequiresServerToAllowReports() {
        val playback = PlaybackState(lastJobId = "job_123", deleteEligible = false)

        assertFalse(
            shouldShowReportTrackAction(AppMode.Server, playback, adminKey = "", allowTrackReports = false)
        )
    }

    @Test
    fun reportTrackActionRequiresServerModeAndCurrentJob() {
        val playback = PlaybackState(lastJobId = "job_123", deleteEligible = false)

        assertFalse(shouldShowReportTrackAction(AppMode.Local, playback, adminKey = "", allowTrackReports = true))
        assertFalse(shouldShowReportTrackAction(null, playback, adminKey = "", allowTrackReports = true))
        assertFalse(
            shouldShowReportTrackAction(
                AppMode.Server,
                playback.copy(lastJobId = null),
                adminKey = "",
                allowTrackReports = true
            )
        )
    }

    @Test
    fun trackReportReasonsKeepWireValuesAndOrder() {
        assertEquals(
            listOf("wrong_track", "bad_audio", "other"),
            TrackReportReason.entries.map { it.value }
        )
    }

    @Test
    fun deleteTrackActionAllowsAdminPastNormalEligibility() {
        val ineligiblePlayback = PlaybackState(
            lastJobId = "job_123",
            deleteEligible = false
        )

        assertFalse(
            shouldShowDeleteTrackAction(
                mode = AppMode.Server,
                playback = ineligiblePlayback,
                adminKey = ""
            )
        )
        assertTrue(
            shouldShowDeleteTrackAction(
                mode = AppMode.Server,
                playback = ineligiblePlayback,
                adminKey = "admin-secret"
            )
        )
    }

    @Test
    fun cancelButtonOnlyShowsOnLocalLoadingScreen() {
        val loadingPlayback = PlaybackState(analysisInFlight = true)
        val idlePlayback = PlaybackState()

        assertTrue(shouldShowLocalLoadingCancel(AppMode.Local, loadingPlayback))
        assertFalse(shouldShowLocalLoadingCancel(AppMode.Server, loadingPlayback))
        assertFalse(shouldShowLocalLoadingCancel(AppMode.Local, idlePlayback))
        // Cancelling an analysis started while casting is allowed (shown on the cast screen).
        assertTrue(
            shouldShowLocalLoadingCancel(
                AppMode.Local,
                loadingPlayback.copy(isCasting = true)
            )
        )
    }

    @Test
    fun castReceiverDetailsFollowReceiverPlaybackReadiness() {
        assertTrue(PlaybackState(isCasting = false).castReceiverDetailsReady())
        assertFalse(
            PlaybackState(
                isCasting = true,
                lastJobId = "job_1",
                castPlaybackState = "loading"
            ).castReceiverDetailsReady()
        )
        assertTrue(
            PlaybackState(
                isCasting = true,
                lastJobId = "job_1",
                castPlaybackState = "playing"
            ).castReceiverDetailsReady()
        )
    }

    @Test
    fun loadingAudioFeedbackDefaultsOff() {
        assertFalse(
            shouldPlayLoadingAudioFeedback(
                UiState(
                    playback = PlaybackState(analysisInFlight = true)
                )
            )
        )
    }

    @Test
    fun loadingAudioFeedbackPlaysForLocalDeviceLoadingWhenEnabled() {
        assertTrue(
            shouldPlayLoadingAudioFeedback(
                UiState(
                    loadingAudioFeedbackEnabled = true,
                    playback = PlaybackState(analysisInFlight = true)
                )
            )
        )
        assertTrue(
            shouldPlayLoadingAudioFeedback(
                UiState(
                    loadingAudioFeedbackEnabled = true,
                    playback = PlaybackState(audioLoading = true)
                )
            )
        )
    }

    @Test
    fun loadingAudioFeedbackDoesNotPlayForCastLoading() {
        assertFalse(
            shouldPlayLoadingAudioFeedback(
                UiState(
                    loadingAudioFeedbackEnabled = true,
                    playback = PlaybackState(
                        analysisInFlight = true,
                        isCasting = true,
                        isCastLoading = true
                    )
                )
            )
        )
    }

    @Test
    fun modeSwitchResetClearsRuntimeState() {
        val current = UiState(
            appMode = AppMode.Local,
            baseUrl = "https://example.com",
            castEnabled = true,
            showAppModeGate = true,
            showBaseUrlPrompt = true,
            localSelectedFileName = "track.mp3",
            localAnalysisJsonPath = "/tmp/analysis.json",
            loadingAudioFeedbackEnabled = true,
            activeTab = TabId.Play,
            topSongsTab = TopSongsTab.Recent,
            searchPanelTab = SearchPanelTab.Upload,
            search = SearchState(query = "abc", topSongsLoading = true),
            playback = PlaybackState(
                jukeboxAudioMode = JukeboxAudioMode.Nightcore,
                analysisInFlight = true,
                analysisMessage = UiText.Raw("Processing audio"),
                audioLoading = true,
                audioLoaded = true,
                analysisLoaded = true,
                hasDisplayTitle = true
            ),
            tuning = TuningState(threshold = 80, justBackwards = true)
        )

        val reset = stateAfterModeChangeReset(
            current = current,
            targetMode = AppMode.Server,
            castEnabled = true
        )

        assertEquals(AppMode.Server, reset.appMode)
        assertFalse(reset.showAppModeGate)
        assertFalse(reset.showBaseUrlPrompt)
        assertEquals(TabId.Top, reset.activeTab)
        assertEquals(TopSongsTab.TopSongs, reset.topSongsTab)
        assertEquals(SearchPanelTab.Search, reset.searchPanelTab)
        assertEquals("", reset.search.query)
        assertFalse(reset.playback.analysisInFlight)
        assertFalse(reset.playback.audioLoading)
        assertFalse(reset.playback.audioLoaded)
        assertEquals(JukeboxAudioMode.Off, reset.playback.jukeboxAudioMode)
        assertNull(reset.localSelectedFileName)
        assertNull(reset.localAnalysisJsonPath)
        assertTrue(reset.loadingAudioFeedbackEnabled)
        assertEquals(TuningState(), reset.tuning)
    }

    @Test
    fun localAnalysisCancelResetsSelectionAndReturnsToInputTab() {
        val current = UiState(
            appMode = AppMode.Local,
            activeTab = TabId.Play,
            localSelectedFileName = "track.mp3",
            localAnalysisJsonPath = "/tmp/local.analysis.json"
        )

        val reset = stateAfterLocalAnalysisCancel(current)

        assertEquals(TabId.Input, reset.activeTab)
        assertNull(reset.localSelectedFileName)
        assertNull(reset.localAnalysisJsonPath)
    }
}
