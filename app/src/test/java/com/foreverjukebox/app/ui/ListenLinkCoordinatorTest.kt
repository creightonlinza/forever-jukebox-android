package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.engine.AnchorParam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenLinkCoordinatorTest {

    @Test
    fun buildShareUrlReturnsNullWhenNoTrackId() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com",
                playback = PlaybackState(playMode = PlaybackMode.Jukebox)
            )
        )

        val shareUrl = coordinator.buildShareUrl()

        assertNull(shareUrl)
    }

    @Test
    fun buildFeedbackHostIsListenLinkOnServerOriginWhenTrackLoaded() {
        val coordinator = createCoordinator(
            state = UiState(
                appMode = AppMode.Server,
                baseUrl = "https://user:pw@example.com/api/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                )
            ),
            tuningParams = "thresh=7&jb=1"
        )

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2?thresh=7&jb=1",
            coordinator.buildFeedbackHost()
        )
    }

    @Test
    fun buildFeedbackHostIsServerOriginWhenNoTrackLoaded() {
        val coordinator = createCoordinator(
            state = UiState(appMode = AppMode.Server, baseUrl = "https://example.com/")
        )

        assertEquals("https://example.com", coordinator.buildFeedbackHost())
    }

    @Test
    fun buildFeedbackHostIsNullInLocalMode() {
        val coordinator = createCoordinator(
            state = UiState(
                appMode = AppMode.Local,
                baseUrl = "https://example.com/",
                playback = PlaybackState(lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2")
            )
        )

        assertNull(coordinator.buildFeedbackHost())
    }

    @Test
    fun buildShareUrlUsesJukeboxTuningParams() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    lastYouTubeId = "dQw4w9WgXcQ",
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                )
            ),
            tuningParams = "thresh=7&jb=1"
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2?thresh=7&jb=1",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlPreservesAnchorBeatTuningParam() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    lastYouTubeId = "dQw4w9WgXcQ",
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                )
            ),
            tuningParams = "thresh=7&ab=22"
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2?thresh=7&ab=22",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlIncludesAudioModeInJukeboxTuningParams() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    jukeboxAudioMode = JukeboxAudioMode.Nightcore,
                    lastYouTubeId = "dQw4w9WgXcQ",
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                )
            ),
            tuningParams = "am=nightcore"
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2?am=nightcore",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlIncludesAudioModeIntensityInJukeboxTuningParams() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    jukeboxAudioMode = JukeboxAudioMode.Nightcore,
                    jukeboxAudioModeIntensity = 150,
                    lastYouTubeId = "dQw4w9WgXcQ",
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                )
            ),
            tuningParams = "am=nightcore&ai=150"
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2?am=nightcore&ai=150",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlUsesReceiverTuningInsteadOfEngineWhileCasting() {
        // While casting the local engine is reset and never sees cast tuning edits; the
        // share URL must be built from the receiver-reported tuning state.
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    isCasting = true,
                    castAudioModeWireValue = "nightcore",
                    castAudioModeIntensity = 150,
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                ),
                tuning = TuningState(
                    threshold = 31,
                    computedThreshold = 29,
                    minProb = 25,
                    maxProb = 60,
                    ramp = 12,
                    justBackwards = true,
                    deletedEdgeIds = listOf(4, 9),
                    anchor = AnchorParam.EdgeId(12)
                )
            ),
            tuningParams = "thresh=99"
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2" +
                "?jb=1&thresh=31&bp=25,60,12&d=4,9&ab=12&am=nightcore&ai=150",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlOmitsQueryWhileCastingWithDefaultTuning() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com/",
                playback = PlaybackState(
                    playMode = PlaybackMode.Jukebox,
                    isCasting = true,
                    castAudioModeWireValue = JukeboxAudioMode.Off.wireValue,
                    lastJobId = "a3f3c0dc73c6476c9db95c227f9206f2"
                )
            ),
            tuningParams = "thresh=99"
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/a3f3c0dc73c6476c9db95c227f9206f2",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlUsesAutocanonizerModeParam() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com",
                playback = PlaybackState(
                    playMode = PlaybackMode.Autocanonizer,
                    lastJobId = "0123456789abcdef0123456789abcdef"
                )
            )
        )

        val shareUrl = coordinator.buildShareUrl()

        assertEquals(
            "https://example.com/listen/0123456789abcdef0123456789abcdef?mode=autocanonizer",
            shareUrl
        )
    }

    @Test
    fun buildShareUrlUsesWubMachineModeParam() {
        val coordinator = createCoordinator(
            state = UiState(
                baseUrl = "https://example.com",
                playback = PlaybackState(
                    playMode = PlaybackMode.WubMachine,
                    lastJobId = "0123456789abcdef0123456789abcdef"
                )
            ),
            tuningParams = "thresh=9"
        )

        assertEquals(
            "https://example.com/listen/0123456789abcdef0123456789abcdef?mode=wubmachine",
            coordinator.buildShareUrl()
        )
    }

    @Test
    fun handleDeepLinkSelectsWubMachineModeWithoutTuning() {
        val playbackModes = mutableListOf<PlaybackMode>()
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            setPlaybackMode = { playbackModes += it },
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink("https://example.com/listen/0123456789abcdef0123456789abcdef?mode=wubmachine&thresh=9")

        assertEquals(listOf(PlaybackMode.WubMachine), playbackModes)
        assertEquals(listOf(LoadRequest("0123456789abcdef0123456789abcdef", null, null, null)), loads)
    }

    @Test
    fun handleDeepLinkLoadsTrackAndTuningForMatchingBase() {
        val playbackModes = mutableListOf<PlaybackMode>()
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            setPlaybackMode = { playbackModes += it },
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink(
            "https://example.com/listen/0123456789abcdef0123456789abcdef?mode=autocanonizer&thresh=9"
        )

        assertEquals(listOf(PlaybackMode.Autocanonizer), playbackModes)
        assertEquals(1, loads.size)
        assertEquals(
            LoadRequest(
                trackId = "0123456789abcdef0123456789abcdef",
                title = null,
                artist = null,
                tuningParams = null
            ),
            loads.single()
        )
    }

    @Test
    fun handleDeepLinkIgnoresNonMatchingHost() {
        val playbackModes = mutableListOf<PlaybackMode>()
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            setPlaybackMode = { playbackModes += it },
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink("https://other.example/listen/yt123?thresh=9")

        assertTrue(playbackModes.isEmpty())
        assertTrue(loads.isEmpty())
    }

    @Test
    fun handleDeepLinkBuildsJukeboxTuningWithoutMode() {
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink("https://example.com/listen/0123456789abcdef0123456789abcdef?thresh=9")

        assertEquals(1, loads.size)
        assertEquals("thresh=9", loads.single().tuningParams)
    }

    @Test
    fun handleDeepLinkPreservesAnchorBeatTuningParam() {
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink("https://example.com/listen/0123456789abcdef0123456789abcdef?thresh=9&ab=22")

        assertEquals(1, loads.size)
        assertEquals("thresh=9&ab=22", loads.single().tuningParams)
    }

    @Test
    fun handleDeepLinkKeepsAudioModeInJukeboxTuningParams() {
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink("https://example.com/listen/0123456789abcdef0123456789abcdef?am=lofi")

        assertEquals(1, loads.size)
        assertEquals("am=lofi", loads.single().tuningParams)
    }

    @Test
    fun handleDeepLinkKeepsAudioModeIntensityInJukeboxTuningParams() {
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink("https://example.com/listen/0123456789abcdef0123456789abcdef?am=nightcore&ai=150")

        assertEquals(1, loads.size)
        assertEquals("am=nightcore&ai=150", loads.single().tuningParams)
    }

    @Test
    fun handleDeepLinkAcceptsCanonicalListenHostWhenBaseDiffers() {
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://jukebox.example.com"),
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        coordinator.handleDeepLink(
            "https://foreverjukebox.com/listen/0123456789abcdef0123456789abcdef?thresh=7&jb=1"
        )

        assertEquals(1, loads.size)
        assertEquals("0123456789abcdef0123456789abcdef", loads.single().trackId)
        assertEquals("thresh=7&jb=1", loads.single().tuningParams)
    }

    @Test
    fun handleDeepLinkIgnoresSourceIds() {
        val playbackModes = mutableListOf<PlaybackMode>()
        val loads = mutableListOf<LoadRequest>()
        val coordinator = createCoordinator(
            state = UiState(baseUrl = "https://example.com"),
            setPlaybackMode = { playbackModes += it },
            loadTrackById = { trackId, title, artist, tuningParams ->
                loads += LoadRequest(trackId, title, artist, tuningParams)
            }
        )

        val handled = listOf(
            "https://example.com/listen/dQw4w9WgXcQ?mode=autocanonizer",
            "https://example.com/listen/soundcloud%3Aartist%2Ftrack",
            "https://foreverjukebox.com/listen/bandcamp:artist.bandcamp.com%2Ftrack%2Fsong"
        ).map(coordinator::handleDeepLink)

        assertEquals(listOf(false, false, false), handled)
        assertTrue(playbackModes.isEmpty())
        assertTrue(loads.isEmpty())
    }

    private fun createCoordinator(
        state: UiState,
        tuningParams: String? = null,
        setPlaybackMode: (PlaybackMode) -> Unit = {},
        loadTrackById: (String, String?, String?, String?) -> Unit = { _, _, _, _ -> }
    ): ListenLinkCoordinator {
        return ListenLinkCoordinator(
            engineTuningParams = { tuningParams },
            getState = { state },
            setPlaybackMode = setPlaybackMode,
            loadTrackById = loadTrackById
        )
    }

    private data class LoadRequest(
        val trackId: String,
        val title: String?,
        val artist: String?,
        val tuningParams: String?
    )
}
