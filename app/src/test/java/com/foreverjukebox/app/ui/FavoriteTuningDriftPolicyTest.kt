package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.engine.AnchorParam
import com.foreverjukebox.app.engine.CustomAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteTuningDriftPolicyTest {

    @Test
    fun findsNoFavoriteWithoutATrackId() {
        assertNull(favoriteForCurrentTrack(UiState()))
    }

    @Test
    fun findsNoFavoriteForAnUnrelatedTrack() {
        val state = stateFor(favorites = listOf(favorite(id = OTHER_JOB_ID)))

        assertNull(favoriteForCurrentTrack(state))
        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun findsAFavoriteStoredUnderTheYouTubeId() {
        val state = stateFor(
            favorites = listOf(favorite(id = YOUTUBE_ID)),
            playback = loadedPlayback().copy(lastYouTubeId = YOUTUBE_ID)
        )

        assertEquals(YOUTUBE_ID, favoriteForCurrentTrack(state)?.uniqueSongId)
    }

    @Test
    fun favoriteTuningIsFoundByJobIdThenByYouTubeId() {
        val byYouTubeId = favorite(id = YOUTUBE_ID, tuningParams = "thresh=20")
        val byJobId = favorite(tuningParams = "jb=1&d=3,5")

        assertEquals("jb=1&d=3,5", favoriteTuningParams(listOf(byYouTubeId, byJobId), JOB_ID, YOUTUBE_ID))
        assertEquals("thresh=20", favoriteTuningParams(listOf(byYouTubeId), JOB_ID, YOUTUBE_ID))
        assertNull(favoriteTuningParams(listOf(byYouTubeId), JOB_ID))
        assertNull(favoriteTuningParams(listOf(favorite(id = OTHER_JOB_ID, tuningParams = "jb=1")), JOB_ID, YOUTUBE_ID))
    }

    @Test
    fun favoriteUnderTheYouTubeIdMovesToTheJobIdUnlessTheJobHasOne() {
        val byYouTubeId = favorite(id = YOUTUBE_ID, tuningParams = "thresh=20")
        val byJobId = favorite(tuningParams = "jb=1")

        assertEquals(
            listOf(byYouTubeId.copy(uniqueSongId = JOB_ID)),
            favoritesWithTrackIdMigrated(listOf(byYouTubeId), YOUTUBE_ID, JOB_ID)
        )
        assertEquals(
            listOf(byJobId),
            favoritesWithTrackIdMigrated(listOf(byYouTubeId, byJobId), YOUTUBE_ID, JOB_ID)
        )
    }

    @Test
    fun onlyAYouTubeSourceIdNamesAVideo() {
        val youtube = TrackAnalysisResult(sourceId = YOUTUBE_ID, sourceProvider = "youtube")

        assertEquals(YOUTUBE_ID, videoTrackIdFromAnalysis(youtube))
        assertNull(videoTrackIdFromAnalysis(youtube.copy(sourceProvider = "soundcloud")))
        assertEquals(YOUTUBE_ID, videoTrackIdFromAnalysis(TrackAnalysisResult(legacyVideoId = YOUTUBE_ID)))
    }

    @Test
    fun reportsNoDriftForAStoredAhParam() {
        val tuned = stateFor(
            favorites = listOf(favorite(tuningParams = "jb=1&ah=1")),
            tuning = TuningState(justBackwards = true)
        )
        val untuned = stateFor(favorites = listOf(favorite(tuningParams = "ah=0")))

        assertFalse(hasFavoriteTuningDrift(tuned, favoriteForCurrentTrack(tuned)))
        assertFalse(hasFavoriteTuningDrift(untuned, favoriteForCurrentTrack(untuned)))
    }

    @Test
    fun reportsNoDriftWhenTuningMatchesTheSavedTuningInAnyKeyOrder() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "am=lofi&jb=1")),
            tuning = TuningState(justBackwards = true),
            playback = loadedPlayback().copy(jukeboxAudioMode = JukeboxAudioMode.Lofi)
        )

        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftForABranchDeletedAfterTheSave() {
        val favorites = listOf(favorite(tuningParams = "d=4"))
        val changed = stateFor(favorites = favorites, tuning = TuningState(deletedEdgeIds = listOf(4, 9)))
        val restored = stateFor(favorites = favorites, tuning = TuningState(deletedEdgeIds = listOf(4)))

        assertTrue(hasFavoriteTuningDrift(changed, favoriteForCurrentTrack(changed)))
        assertFalse(hasFavoriteTuningDrift(restored, favoriteForCurrentTrack(restored)))
    }

    @Test
    fun reportsDriftWhenTuningDiffersFromTheSavedTuning() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "jb=1&am=lofi")),
            tuning = TuningState(justBackwards = true)
        )

        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsNoDriftWhileTheSavedCustomAnchorIsInForce() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "ab=289-23")),
            tuning = TuningState(anchor = AnchorParam.Custom(CustomAnchor(289, 23)))
        )

        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhenAResetClearsTheSavedCustomAnchor() {
        val state = stateFor(favorites = listOf(favorite(tuningParams = "ab=289-23")))

        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhenThePlayModeDiffersFromTheSavedPlayMode() {
        val state = stateFor(
            favorites = listOf(favorite(playMode = null)),
            playback = loadedPlayback().copy(playMode = PlaybackMode.Autocanonizer)
        )

        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsNoDriftForALegacyFavoriteWithNothingSaved() {
        val state = stateFor(favorites = listOf(favorite(tuningParams = null, playMode = null)))

        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsNoDriftForAnAutocanonizerFavoritePlayedInAutocanonizer() {
        // Autocanonizer ignores tuning, so live branch tuning is not part of the comparison.
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = null, playMode = FavoritePlayMode.Autocanonizer)),
            tuning = TuningState(justBackwards = true),
            playback = loadedPlayback().copy(playMode = PlaybackMode.Autocanonizer)
        )

        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun buildsLiveTuningFromTheReceiverWhileCasting() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "jb=1&am=daycore")),
            tuning = TuningState(justBackwards = true),
            playback = loadedPlayback().copy(
                isCasting = true,
                castTotalBeats = 400,
                castAudioModeWireValue = "daycore",
                jukeboxAudioMode = JukeboxAudioMode.Off
            )
        )

        assertEquals("jb=1&am=daycore", liveTuningParams(state))
        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsNoDriftWhileCastingBeforeTheReceiverReports() {
        // Cast connect resets the mirrored tuning, which would read as drift for one round trip.
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "jb=1")),
            playback = loadedPlayback().copy(isCasting = true, castTotalBeats = null)
        )

        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsNoDriftWhileCastingWhenTheReceiverReportsTheSavedThreshold() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "thresh=31")),
            tuning = TuningState(threshold = 31, computedThreshold = 31),
            playback = castingPlayback(castTotalBeats = 400)
        )

        assertEquals("thresh=31", liveTuningParams(state))
        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhileCastingWhenTheReceiverReportsAutoAgainstASavedThreshold() {
        // The receiver reporting no threshold means it is choosing one per track, which is a
        // different tuning from one that names a number — even the same number.
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "thresh=31")),
            tuning = TuningState(threshold = null, computedThreshold = 31),
            playback = castingPlayback(castTotalBeats = 400)
        )

        assertNull(liveTuningParams(state))
        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhileCastingWhenTheSavedThresholdIsNotTheReceiverAutoValue() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "thresh=45")),
            tuning = TuningState(threshold = 31, computedThreshold = 31),
            playback = castingPlayback(castTotalBeats = 400)
        )

        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun holdsTheThresholdComparisonUntilTheReceiverReportsForTheCurrentTrack() {
        // Casting preserves the mirrored computedThreshold across a track change, so until a status
        // arrives it can still describe the previous track. The saved threshold must not be read
        // against that stale auto value; castTotalBeats is what marks the status as arrived.
        val staleAutoThreshold = TuningState(threshold = 29, computedThreshold = 29)
        val favorites = listOf(favorite(tuningParams = "thresh=29"))
        val beforeStatus = stateFor(
            favorites = favorites,
            tuning = staleAutoThreshold,
            playback = castingPlayback(castTotalBeats = null)
        )

        assertFalse(hasFavoriteTuningDrift(beforeStatus, favoriteForCurrentTrack(beforeStatus)))

        // The status lands and carries totalBeats and computedThreshold together, so the comparison
        // resumes against the current track's auto value.
        val afterStatus = stateFor(
            favorites = favorites,
            tuning = TuningState(threshold = 31, computedThreshold = 31),
            playback = castingPlayback(castTotalBeats = 400)
        )

        assertTrue(hasFavoriteTuningDrift(afterStatus, favoriteForCurrentTrack(afterStatus)))
    }

    @Test
    fun emitsThresholdOnceTheGraphReportsItsComputedValue() {
        val state = stateFor(tuning = TuningState(threshold = 45, computedThreshold = 29))

        assertEquals("thresh=45", liveTuningParams(state))
    }

    @Test
    fun reportsNoDriftOnceTheThresholdIsBackOnAuto() {
        // Returning the slider to the auto value un-pins it, so the tuning the favorite saved
        // nothing for reads as nothing again.
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = null)),
            tuning = TuningState(threshold = null, computedThreshold = 30)
        )

        assertNull(liveTuningParams(state))
        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhenAChosenThresholdDiffersFromTheAutoThreshold() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = null)),
            tuning = TuningState(threshold = 45, computedThreshold = 30)
        )

        assertEquals("thresh=45", liveTuningParams(state))
        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsNoDriftWhileCastingForASavedModeTheReceiverCannotPlay() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "jb=1&am=swing")),
            tuning = TuningState(justBackwards = true),
            playback = castingPlayback(castTotalBeats = 400).copy(castSupportedAudioModes = RECEIVER_MODES)
        )

        assertFalse(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhileCastingWhenTheReceiverPlaysAnotherModeThanTheSavedPhoneOnlyMode() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "am=eight_bit")),
            playback = castingPlayback(castTotalBeats = 400).copy(
                castSupportedAudioModes = RECEIVER_MODES,
                castAudioModeWireValue = "nightcore"
            )
        )

        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun reportsDriftWhileCastingForASavedModeTheReceiverCanPlayButDoesNot() {
        val state = stateFor(
            favorites = listOf(favorite(tuningParams = "am=nightcore")),
            playback = castingPlayback(castTotalBeats = 400).copy(castSupportedAudioModes = RECEIVER_MODES)
        )

        assertTrue(hasFavoriteTuningDrift(state, favoriteForCurrentTrack(state)))
    }

    @Test
    fun aStarUpdateOutsideJukeboxSavesOnlyThePlayMode() {
        val other = favorite(id = OTHER_JOB_ID, tuningParams = "jb=1")
        for (mode in listOf(PlaybackMode.Autocanonizer, PlaybackMode.WubMachine)) {
            val state = stateFor(
                favorites = listOf(
                    favorite(tuningParams = "jb=1&d=3,5"),
                    favorite(id = YOUTUBE_ID, tuningParams = "thresh=45"),
                    other
                ),
                playback = loadedPlayback().copy(lastYouTubeId = YOUTUBE_ID, playMode = mode)
            )
            val savedMode = mode.toFavoritePlayModeOrNull()

            assertEquals(
                mode.name,
                listOf(
                    favorite(tuningParams = "jb=1&d=3,5", playMode = savedMode),
                    favorite(id = YOUTUBE_ID, tuningParams = "thresh=45", playMode = savedMode),
                    other
                ),
                favoritesUpdatedFromCurrentTrack(state) { null }
            )
        }
    }

    @Test
    fun aStarUpdateInJukeboxSavesTheLiveTuningAndPlayMode() {
        val favorites = listOf(
            favorite(tuningParams = "jb=1&am=instrumental", playMode = FavoritePlayMode.Autocanonizer)
        )
        val onDevice = stateFor(favorites = favorites)
        val casting = stateFor(
            favorites = favorites,
            tuning = TuningState(justBackwards = true, deletedEdgeIds = listOf(4)),
            playback = castingPlayback(castTotalBeats = 400)
        )

        assertEquals(
            listOf(favorite(tuningParams = "thresh=45")),
            favoritesUpdatedFromCurrentTrack(onDevice) { "thresh=45" }
        )
        assertEquals(
            listOf(favorite(tuningParams = "jb=1&am=instrumental")),
            favoritesUpdatedFromCurrentTrack(onDevice) { "jb=1" }
        )
        assertEquals(
            listOf(favorite(tuningParams = "jb=1&d=4")),
            favoritesUpdatedFromCurrentTrack(casting) { "stale-engine-params" }
        )
    }

    private fun stateFor(
        favorites: List<FavoriteTrack> = emptyList(),
        tuning: TuningState = TuningState(),
        playback: PlaybackState = loadedPlayback()
    ): UiState = UiState(favorites = favorites, tuning = tuning, playback = playback)

    private fun loadedPlayback(): PlaybackState = PlaybackState(
        lastJobId = JOB_ID,
        audioLoaded = true,
        analysisLoaded = true
    )

    private fun castingPlayback(castTotalBeats: Int?): PlaybackState = loadedPlayback().copy(
        isCasting = true,
        castTotalBeats = castTotalBeats
    )

    private fun favorite(
        id: String = JOB_ID,
        tuningParams: String? = null,
        playMode: FavoritePlayMode? = null
    ): FavoriteTrack = FavoriteTrack(
        uniqueSongId = id,
        title = "Title",
        artist = "Artist",
        tuningParams = tuningParams,
        playMode = playMode
    )

    private companion object {
        const val JOB_ID = "a3f3c0dc73c6476c9db95c227f9206f2"
        const val OTHER_JOB_ID = "b4e4d1ed84d7587dae0a6d338a0317f3"
        const val YOUTUBE_ID = "dQw4w9WgXcQ"
        val RECEIVER_MODES = listOf(
            AudioModeOption("off", UiText.Raw("Off")),
            AudioModeOption("nightcore", UiText.Raw("Nightcore"))
        )
    }
}
