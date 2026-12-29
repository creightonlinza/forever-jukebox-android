package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.SavedPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistTest {
    private val allAvailable: (PlaylistTrack) -> Boolean = { true }

    @Test
    fun emptyPlaylistIsNotInitialized() {
        val playlist = JukeboxPlaylistState()

        assertFalse(playlist.isInitialized())
        assertFalse(playlist.isActive())
        assertFalse(shouldShowPlaylistControls(playlist))
        assertNull(playlist.currentTrack())
    }

    @Test
    fun initializePlaylistKeepsCurrentAsFirstTrack() {
        val current = track("current")
        val next = track("next")

        val playlist = initializePlaylist(current, next)

        assertTrue(playlist.isInitialized())
        assertEquals(listOf(current, next), playlist.tracks)
        assertEquals(0, playlist.currentIndex)
        assertEquals(current, playlist.currentTrack())
        assertTrue(playlist.isActive())
        assertTrue(shouldShowPlaylistControls(playlist))
        assertTrue(shouldShowActivePlaylistControls(playlist))
    }

    @Test
    fun appendTrackDoesNotSelectNewTrack() {
        val current = track("current")
        val next = track("next")
        val extra = track("extra")

        val playlist = initializePlaylist(current, next).appendTrack(extra)

        assertEquals(listOf(current, next, extra), playlist.tracks)
        assertEquals(0, playlist.currentIndex)
    }

    @Test
    fun appendTrackIgnoresDuplicate() {
        val current = track("current")
        val next = track("next")

        val playlist = initializePlaylist(current, next).appendTrack(next)

        assertEquals(listOf(current, next), playlist.tracks)
        assertEquals(0, playlist.currentIndex)
    }

    @Test
    fun appendTrackDoesNotGrowBeyondMaxPlaylistTracks() {
        val tracks = (1..MAX_PLAYLIST_TRACKS).map { track("track-$it") }
        val playlist = JukeboxPlaylistState(tracks = tracks, currentIndex = 0)

        val updated = playlist.appendTrack(track("extra"))

        assertEquals(tracks, updated.tracks)
        assertEquals(0, updated.currentIndex)
    }

    @Test
    fun replaceCurrentTrackWithNewTrackKeepsCurrentSlot() {
        val first = track("A")
        val current = track("B")
        val last = track("C")
        val replacement = track("D")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(first, current, last),
            currentIndex = 1
        )

        val updated = playlist.replaceCurrentTrackWith(replacement)

        assertEquals(listOf(first, replacement, last), updated.tracks)
        assertEquals(1, updated.currentIndex)
        assertEquals(replacement, updated.currentTrack())
    }

    @Test
    fun replaceCurrentTrackWithNoKnownTuningKeyKeepsTheEntryTuning() {
        val current = track("B", tuningParams = "jb=1")
        val playlist = JukeboxPlaylistState(tracks = listOf(track("A"), current), currentIndex = 1)

        assertEquals(current, playlist.replaceCurrentTrackWith(track("B", tuningParams = "ah=1")).currentTrack())
        assertEquals(
            "am=instrumental",
            playlist.replaceCurrentTrackWith(track("B", tuningParams = "am=instrumental")).currentTrack()?.tuningParams
        )
    }

    @Test
    fun replaceCurrentTrackWithDuplicateAfterCurrentMergesIntoCurrentSlot() {
        val first = track("A")
        val current = track("B")
        val middle = track("C")
        val duplicate = track("D", tuningParams = "jb=duplicate")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(first, current, middle, duplicate),
            currentIndex = 1
        )

        val updated = playlist.replaceCurrentTrackWith(track("D", tuningParams = "ignored"))

        assertEquals(listOf(first, duplicate, middle), updated.tracks)
        assertEquals(1, updated.currentIndex)
        assertEquals(duplicate, updated.currentTrack())
    }

    @Test
    fun replaceCurrentTrackWithDuplicateBeforeCurrentPreservesValidCurrentIndex() {
        val first = track("A")
        val duplicate = track("D", tuningParams = "jb=duplicate")
        val current = track("B")
        val last = track("C")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(first, duplicate, current, last),
            currentIndex = 2
        )

        val updated = playlist.replaceCurrentTrackWith(track("D", tuningParams = "ignored"))

        assertEquals(listOf(first, duplicate, last), updated.tracks)
        assertEquals(1, updated.currentIndex)
        assertEquals(duplicate, updated.currentTrack())
    }

    @Test
    fun replaceCurrentTrackWithCurrentDuplicateLeavesPlaylistUnchanged() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), track("B"), track("C")),
            currentIndex = 1
        )

        val updated = playlist.replaceCurrentTrackWith(track("B"))

        assertEquals(playlist, updated)
    }

    @Test
    fun replaceCurrentTrackWithCurrentDuplicateRefreshesMissingMetadata() {
        val current = track("B", title = null, artist = null)
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), current, track("C")),
            currentIndex = 1
        )

        val updated = playlist.replaceCurrentTrackWith(
            track("B", title = "Resolved Title", artist = "Resolved Artist")
        )

        assertEquals("Resolved Title", updated.currentTrack()?.title)
        assertEquals("Resolved Artist", updated.currentTrack()?.artist)
    }

    @Test
    fun replaceCurrentTrackWithCurrentDuplicateKeepsMetadataWhenIncomingIsBlank() {
        val current = track("B", title = "Existing Title", artist = "Existing Artist")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), current, track("C")),
            currentIndex = 1
        )

        val updated = playlist.replaceCurrentTrackWith(
            track("B", title = "  ", artist = "")
        )

        assertEquals(current, updated.currentTrack())
    }

    @Test
    fun skipAvailabilityTracksCurrentIndex() {
        val playlist = initializePlaylist(track("current"), track("next"))

        assertFalse(playlist.canSkipPrevious(allAvailable))
        assertTrue(playlist.canSkipNext(allAvailable))

        val selectedNext = playlist.selectTrackAt(1)

        assertTrue(selectedNext.canSkipPrevious(allAvailable))
        assertFalse(selectedNext.canSkipNext(allAvailable))
    }

    @Test
    fun canSelectTrackAtExcludesCurrentTrack() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), track("B"), track("C")),
            currentIndex = 1
        )

        assertTrue(playlist.canSelectTrackAt(0, allAvailable))
        assertFalse(playlist.canSelectTrackAt(1, allAvailable))
        assertTrue(playlist.canSelectTrackAt(2, allAvailable))
        assertFalse(playlist.canSelectTrackAt(-1, allAvailable))
        assertFalse(playlist.canSelectTrackAt(3, allAvailable))
    }

    @Test
    fun skipAvailabilityFollowsOrderAfterReplacement() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), track("B"), track("C")),
            currentIndex = 1
        ).replaceCurrentTrackWith(track("D"))

        assertTrue(playlist.canSkipPrevious(allAvailable))
        assertTrue(playlist.canSkipNext(allAvailable))
        assertEquals(track("A"), playlist.selectTrackAt(0).currentTrack())
        assertEquals(track("C"), playlist.selectTrackAt(2).currentTrack())
    }

    @Test
    fun playlistIndexAfterTrackEndRequiresEndingModeAndNextTrack() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), track("B"), track("C")),
            currentIndex = 1
        )
        val canonizer = UiState(playback = PlaybackState(playMode = PlaybackMode.Autocanonizer), playlist = playlist)

        assertEquals(2, playlistIndexAfterTrackEnd(canonizer, PlaybackMode.Autocanonizer))
        assertNull(playlistIndexAfterTrackEnd(canonizer, PlaybackMode.WubMachine))
        val atEnd = canonizer.copy(playlist = playlist.copy(currentIndex = 2))
        assertNull(playlistIndexAfterTrackEnd(atEnd, PlaybackMode.Autocanonizer))
        assertNull(
            playlistIndexAfterTrackEnd(
                canonizer.copy(appMode = AppMode.Server, offline = true),
                PlaybackMode.Autocanonizer
            )
        )
    }

    @Test
    fun skipsPassOverUnavailableEntriesWithoutWrapping() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), track("B"), track("C"), track("D"), track("E")),
            currentIndex = 2
        )
        val available: (PlaylistTrack) -> Boolean = { it.id in setOf("A", "C", "E") }

        assertEquals(4, playlist.nextAvailableIndex(available))
        assertEquals(0, playlist.previousAvailableIndex(available))
        assertFalse(playlist.canSelectTrackAt(1, available))
        assertTrue(playlist.canSelectTrackAt(4, available))
        val onlyCurrent: (PlaylistTrack) -> Boolean = { it.id == "C" }
        assertFalse(playlist.canSkipNext(onlyCurrent))
        assertFalse(playlist.canSkipPrevious(onlyCurrent))
        assertNull(playlist.copy(currentIndex = 4).nextAvailableIndex(allAvailable))
    }

    @Test
    fun skipProbesFirstOnlyWhenTheNeighborIsUnavailableBecauseTheServerDidNotAnswer() {
        val cache = ServerTrackCacheSnapshot(cachedJobIds = setOf("A"))
        val state = UiState(
            appMode = AppMode.Server,
            offline = true,
            serverTrackCache = cache,
            playlist = JukeboxPlaylistState(tracks = listOf(track("A"), track("B"), track("C")), currentIndex = 1)
        )
        val noAnswer = ServerReachabilityState(serverResponded = false)

        assertTrue(shouldProbeBeforePlaylistSkip(state, noAnswer, forward = true))
        assertFalse(shouldProbeBeforePlaylistSkip(state, noAnswer, forward = false))
        assertFalse(shouldProbeBeforePlaylistSkip(state, noAnswer.copy(hasNetwork = false), forward = true))
        val atEnd = state.copy(playlist = state.playlist.copy(currentIndex = 2))
        assertFalse(shouldProbeBeforePlaylistSkip(atEnd, noAnswer, forward = true))
        val loading = state.copy(playback = PlaybackState(audioLoading = true))
        assertFalse(shouldProbeBeforePlaylistSkip(loading, noAnswer, forward = true))
    }

    @Test
    fun skipAfterProbeRunsOnlyWhenPlaylistPositionAndPlaybackAreUnchanged() {
        val ended = UiState(
            playback = PlaybackState(playMode = PlaybackMode.Autocanonizer, isRunning = false),
            playlist = JukeboxPlaylistState(tracks = listOf(track("A"), track("B"), track("C")), currentIndex = 0)
        )
        val origin = playlistSkipOrigin(ended)

        assertTrue(shouldSkipAfterProbe(origin, ended))
        assertFalse(shouldSkipAfterProbe(origin, ended.copy(playback = ended.playback.copy(isRunning = true))))
        assertFalse(shouldSkipAfterProbe(origin, ended.copy(playlist = ended.playlist.selectTrackAt(2))))
        assertTrue(shouldSkipAfterProbe(origin, ended.copy(playlist = ended.playlist.removeTrackAt(1))))
    }

    @Test
    fun continueListeningNeedsAnAvailableResumeTrack() {
        val playlist = JukeboxPlaylistState(tracks = listOf(track("A"), track("B")), currentIndex = -1, resumeIndex = 1)
        val online = UiState(appMode = AppMode.Server, playlist = playlist)

        assertTrue(canContinueListening(online))
        assertFalse(canContinueListening(online.copy(offline = true)))
        val cachedB = ServerTrackCacheSnapshot(cachedJobIds = setOf("B"))
        assertTrue(canContinueListening(online.copy(offline = true, serverTrackCache = cachedB)))
        assertFalse(canContinueListening(online.copy(playlist = playlist.copy(resumeIndex = -1))))
    }

    @Test
    fun restoredSavedPlaylistIsInactiveWithNoSkipAvailability() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two", tuningParams = "jb=1&thresh=7")),
            currentIndex = -1
        )

        assertTrue(playlist.isInitialized())
        assertFalse(playlist.isActive())
        assertTrue(playlist.isInactiveSavedPlaylist())
        assertNull(playlist.currentTrack())
        assertFalse(playlist.canSkipPrevious(allAvailable))
        assertFalse(playlist.canSkipNext(allAvailable))
        assertTrue(shouldShowPlaylistControls(playlist))
        assertFalse(shouldShowActivePlaylistControls(playlist))
        assertEquals("jb=1&thresh=7", playlist.tracks[1].tuningParams)
    }

    @Test
    fun selectingInactiveSavedPlaylistTrackActivatesIt() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two", tuningParams = "am=nightcore")),
            currentIndex = -1
        )

        val selected = playlist.selectTrackAt(1)

        assertTrue(selected.isActive())
        assertEquals(1, selected.currentIndex)
        assertEquals("am=nightcore", selected.currentTrack()?.tuningParams)
    }

    @Test
    fun localAndServerTracksWithSameIdAreDistinct() {
        val server = track("same", PlaylistTrackType.Server)
        val local = track("same", PlaylistTrackType.LocalCached)

        val playlist = initializePlaylist(server, local)

        assertEquals(listOf(server, local), playlist.tracks)
    }

    @Test
    fun deletedLocalTrackLeavesThePlaylistSoNextSkipsPastIt() {
        val current = track("local-a", type = PlaylistTrackType.LocalCached)
        val deleted = track("local-b", type = PlaylistTrackType.LocalCached)
        val after = track("local-c", type = PlaylistTrackType.LocalCached)
        val playlist = JukeboxPlaylistState(tracks = listOf(current, deleted, after), currentIndex = 0)

        val updated = playlist.withoutDeletedLocalTrack("local-b")

        assertEquals(listOf(current, after), updated.tracks)
        assertEquals(0, updated.currentIndex)
        assertEquals(after, updated.tracks[updated.currentIndex + 1])
    }

    @Test
    fun deletedLocalTrackKeepsTheCurrentEntryAndOnlyMatchesLocalEntries() {
        val current = track("local-a", type = PlaylistTrackType.LocalCached)
        val serverWithSameId = track("local-a")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(serverWithSameId, current, track("local-a", type = PlaylistTrackType.LocalCached)),
            currentIndex = 1
        )

        val updated = playlist.withoutDeletedLocalTrack("local-a")

        assertEquals(listOf(serverWithSameId, current), updated.tracks)
        assertEquals(1, updated.currentIndex)
    }

    @Test
    fun deletedLocalTrackShiftsTheSavedResumePoint() {
        val resume = track("local-c", type = PlaylistTrackType.LocalCached)
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("local-b", type = PlaylistTrackType.LocalCached), track("one"), resume),
            currentIndex = -1,
            resumeIndex = 2
        )

        val updated = playlist.withoutDeletedLocalTrack("local-b")

        assertEquals(resume, updated.resumeTrack())
    }

    @Test
    fun deletingATrackOutsideThePlaylistChangesNothing() {
        val playlist = initializePlaylist(track("current"), track("next"))

        assertEquals(playlist, playlist.withoutDeletedLocalTrack("local-z"))
    }

    @Test
    fun removeTrackAtRefusesCurrentTrack() {
        val playlist = initializePlaylist(track("current"), track("next"))

        val updated = playlist.removeTrackAt(0)

        assertEquals(playlist, updated)
        assertFalse(playlist.canRemoveTrackAt(0))
    }

    @Test
    fun removeTrackAtKeepsTheActiveTrackAsOneTrackPlaylist() {
        val current = track("current")
        val playlist = initializePlaylist(current, track("next"))

        val updated = playlist.removeTrackAt(1)

        assertEquals(singleTrackPlaylist(current), updated)
        assertFalse(shouldShowPlaylistControls(updated))
        assertEquals(0, updated.persistedLastIndex())
    }

    @Test
    fun removeTrackAtWhileInactiveShiftsResumeIndexPastTheRemovedTrack() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("three")),
            currentIndex = -1,
            resumeIndex = 2
        )

        val updated = playlist.removeTrackAt(0)

        assertEquals(listOf(track("two"), track("three")), updated.tracks)
        assertEquals(1, updated.resumeIndex)
        assertEquals(track("three"), updated.resumeTrack())
    }

    @Test
    fun removeTrackAtWhileInactiveClearsResumeIndexWhenRemovingTheResumeTrack() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = -1,
            resumeIndex = 1
        )

        val updated = playlist.removeTrackAt(1)

        assertEquals(listOf(track("one")), updated.tracks)
        assertNull(updated.resumeTrack())
        assertNull(updated.persistedLastIndex())
    }

    @Test
    fun resumeTrackIsIgnoredWhileActive() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 1,
            resumeIndex = 0
        )

        assertNull(playlist.resumeTrack())
        assertEquals(1, playlist.persistedLastIndex())
        assertEquals(track("two"), playlist.deactivate().resumeTrack())
        assertEquals(playlist.deactivate(), playlist.deactivate().deactivate())
    }

    @Test
    fun adoptOutsideTrackReplacesInactiveSavedPlaylistWithOneTrack() {
        val saved = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = -1,
            resumeIndex = 1
        )
        val picked = track("picked")

        assertEquals(singleTrackPlaylist(picked), saved.adoptOutsideTrack(picked))
        assertEquals(singleTrackPlaylist(picked), JukeboxPlaylistState().adoptOutsideTrack(picked))
    }

    @Test
    fun adoptOutsideTrackReplacesTheActiveEntry() {
        val playlist = initializePlaylist(track("current"), track("next"))
        val picked = track("picked")

        val updated = playlist.adoptOutsideTrack(picked)

        assertEquals(listOf(picked, track("next")), updated.tracks)
        assertEquals(0, updated.currentIndex)
    }

    @Test
    fun adoptPreservedTrackBecomesOneTrackPlaylistBelowTwoTracks() {
        val linked = track("linked")

        assertEquals(singleTrackPlaylist(linked), JukeboxPlaylistState().adoptPreservedTrack(linked))
        assertEquals(
            singleTrackPlaylist(linked),
            JukeboxPlaylistState(tracks = listOf(track("one")), currentIndex = -1, resumeIndex = 0)
                .adoptPreservedTrack(linked)
        )
    }

    @Test
    fun adoptPreservedTrackActivatesAnExistingEntry() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two", title = null)),
            currentIndex = -1,
            resumeIndex = 0
        )

        val updated = playlist.adoptPreservedTrack(track("two", title = "Two"))

        assertEquals(1, updated.currentIndex)
        assertEquals("Two", updated.tracks[1].title)
        assertEquals(2, updated.tracks.size)
    }

    @Test
    fun adoptPreservedTrackAppendsAndActivatesANewEntry() {
        val playlist = initializePlaylist(track("one"), track("two"))
        val linked = track("linked")

        val updated = playlist.adoptPreservedTrack(linked)

        assertEquals(listOf(track("one"), track("two"), linked), updated.tracks)
        assertEquals(2, updated.currentIndex)
    }

    @Test
    fun adoptPreservedTrackOverwritesTheLastSlotWhenFull() {
        val tracks = (1..MAX_PLAYLIST_TRACKS).map { track("t$it") }
        val playlist = JukeboxPlaylistState(tracks = tracks, currentIndex = 0)
        val linked = track("linked")

        val updated = playlist.adoptPreservedTrack(linked)

        assertEquals(MAX_PLAYLIST_TRACKS, updated.tracks.size)
        assertEquals(linked, updated.tracks.last())
        assertEquals(MAX_PLAYLIST_TRACKS - 1, updated.currentIndex)
    }

    @Test
    fun clearedKeepingCurrentKeepsOnlyThePlayingTrack() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("three")),
            currentIndex = 1
        )

        assertEquals(singleTrackPlaylist(track("two")), playlist.clearedKeepingCurrent())
        assertEquals(JukeboxPlaylistState(), playlist.deactivate().clearedKeepingCurrent())
    }

    @Test
    fun restoredSavedPlaylistStateMapsLastIndexOntoPlayableTracks() {
        val saved = SavedPlaylist(
            tracks = listOf(
                track("local", type = PlaylistTrackType.LocalCached).toSavedPlaylistTrack(),
                track("one").toSavedPlaylistTrack(),
                track("two").toSavedPlaylistTrack()
            ),
            lastIndex = 2
        )

        val restored = restoredSavedPlaylistState(saved, AppMode.Server, emptyList())

        assertEquals(listOf(track("one"), track("two")), restored.tracks)
        assertEquals(-1, restored.currentIndex)
        assertEquals(track("two"), restored.resumeTrack())
    }

    @Test
    fun restoredSavedPlaylistStateDefaultsResumeToFirstTrack() {
        val saved = SavedPlaylist(
            tracks = listOf(track("one").toSavedPlaylistTrack(), track("two").toSavedPlaylistTrack())
        )

        assertEquals(track("one"), restoredSavedPlaylistState(saved, AppMode.Server, emptyList()).resumeTrack())
        assertEquals(
            track("one"),
            restoredSavedPlaylistState(saved.copy(lastIndex = 7), AppMode.Server, emptyList()).resumeTrack()
        )
    }

    @Test
    fun restoredSavedPlaylistStateHonorsAClearedResumePoint() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = -1,
            resumeIndex = 1
        ).removeTrackAt(1)

        val saved = mergedSavedPlaylist(SavedPlaylist(), playlist, AppMode.Server)
        val restored = restoredSavedPlaylistState(saved, AppMode.Server, emptyList())

        assertEquals(SAVED_PLAYLIST_NO_RESUME, saved.lastIndex)
        assertEquals(playlist, restored)
        assertNull(restored.resumeTrack())
    }

    @Test
    fun mergedSavedPlaylistKeepsTheOtherModesTracks() {
        val local = track("local", type = PlaylistTrackType.LocalCached)
        val previous = SavedPlaylist(
            tracks = listOf(track("one").toSavedPlaylistTrack(), track("two").toSavedPlaylistTrack()),
            lastIndex = 1
        )

        val saved = mergedSavedPlaylist(previous, singleTrackPlaylist(local), AppMode.Local)

        assertEquals(
            listOf(local.toSavedPlaylistTrack()) + previous.tracks,
            saved.tracks
        )
        assertEquals(0, saved.lastIndex)
        assertEquals(
            listOf(track("one"), track("two")),
            restoredSavedPlaylistState(saved, AppMode.Server, emptyList()).tracks
        )
    }

    @Test
    fun mergedSavedPlaylistReplacesTheCurrentModesTracks() {
        val previous = SavedPlaylist(
            tracks = listOf(track("one").toSavedPlaylistTrack(), track("two").toSavedPlaylistTrack()),
            lastIndex = 1
        )

        val replaced = mergedSavedPlaylist(previous, singleTrackPlaylist(track("picked")), AppMode.Server)
        val cleared = mergedSavedPlaylist(previous, JukeboxPlaylistState(), AppMode.Server)

        assertEquals(SavedPlaylist(listOf(track("picked").toSavedPlaylistTrack()), lastIndex = 0), replaced)
        assertEquals(SavedPlaylist(), cleared)
    }

    @Test
    fun restoredSavedPlaylistStateAcceptsASingleTrack() {
        val saved = SavedPlaylist(tracks = listOf(track("only").toSavedPlaylistTrack()), lastIndex = 0)

        val restored = restoredSavedPlaylistState(saved, AppMode.Server, emptyList())

        assertEquals(track("only"), restored.resumeTrack())
        assertFalse(shouldShowPlaylistControls(restored))
    }

    @Test
    fun restoredSavedPlaylistStateIsEmptyWhenNothingIsPlayable() {
        val saved = SavedPlaylist(tracks = listOf(track("one").toSavedPlaylistTrack()), lastIndex = 0)

        assertEquals(JukeboxPlaylistState(), restoredSavedPlaylistState(saved, AppMode.Local, emptyList()))
        assertEquals(JukeboxPlaylistState(), restoredSavedPlaylistState(saved, null, emptyList()))
    }

    @Test
    fun removeTrackAtAdjustsCurrentIndexWhenRemovingBeforeCurrent() {
        val current = track("current")
        val next = track("next")
        val extra = track("extra")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(current, next, extra),
            currentIndex = 2
        )

        val updated = playlist.removeTrackAt(1)

        assertEquals(listOf(current, extra), updated.tracks)
        assertEquals(1, updated.currentIndex)
        assertEquals(extra, updated.currentTrack())
    }

    @Test
    fun moveTrackKeepsTheCurrentTrackWhenMovingIt() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("three")),
            currentIndex = 0
        )

        val updated = playlist.moveTrack(0, 2)

        assertEquals(listOf(track("two"), track("three"), track("one")), updated.tracks)
        assertEquals(2, updated.currentIndex)
        assertEquals(track("one"), updated.currentTrack())
        assertFalse(updated.canSkipNext(allAvailable))
        assertTrue(updated.canSkipPrevious(allAvailable))
    }

    @Test
    fun moveTrackShiftsTheCurrentTrackPastTheMovedEntry() {
        val tracks = listOf(track("one"), track("two"), track("three"), track("four"))
        val playlist = JukeboxPlaylistState(tracks = tracks, currentIndex = 1)

        val movedDownPast = playlist.moveTrack(0, 3)
        val movedUpPast = playlist.moveTrack(3, 0)
        val movedBehind = playlist.moveTrack(2, 3)

        assertEquals(track("two"), movedDownPast.currentTrack())
        assertEquals(0, movedDownPast.currentIndex)
        assertEquals(track("two"), movedUpPast.currentTrack())
        assertEquals(2, movedUpPast.currentIndex)
        assertEquals(1, movedBehind.currentIndex)
    }

    @Test
    fun moveTrackWhileInactiveKeepsTheResumeTrack() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("three")),
            currentIndex = -1,
            resumeIndex = 1
        )

        val updated = playlist.moveTrack(2, 0)

        assertEquals(listOf(track("three"), track("one"), track("two")), updated.tracks)
        assertEquals(-1, updated.currentIndex)
        assertEquals(track("two"), updated.resumeTrack())
        assertEquals(2, updated.persistedLastIndex())
    }

    @Test
    fun moveTrackIgnoresOutOfRangeAndNoOpMoves() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 0
        )

        assertEquals(playlist, playlist.moveTrack(0, 0))
        assertEquals(playlist, playlist.moveTrack(-1, 1))
        assertEquals(playlist, playlist.moveTrack(0, 2))
    }

    @Test
    fun playlistMoveForMapsTheDraggedKeyBetweenOrders() {
        val playlistKeys = listOf("a", "b", "c", "d")

        assertEquals(0 to 2, playlistMoveFor(playlistKeys, listOf("b", "c", "a", "d"), "a"))
        assertEquals(3 to 1, playlistMoveFor(playlistKeys, listOf("a", "d", "b", "c"), "d"))
    }

    @Test
    fun playlistMoveForIgnoresUnmovedAndMissingKeys() {
        val playlistKeys = listOf("a", "b", "c")

        assertNull(playlistMoveFor(playlistKeys, playlistKeys, "b"))
        assertNull(playlistMoveFor(playlistKeys, listOf("b", "a", "c"), "z"))
        assertNull(playlistMoveFor(playlistKeys, listOf("b", "c"), "a"))
        assertNull(playlistMoveFor(listOf("b", "c"), listOf("b", "a", "c"), "a"))
    }

    @Test
    fun playlistMoveForAppliedWithMoveTrackReproducesTheDraggedOrder() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("three")),
            currentIndex = 1
        )
        val playlistKeys = playlist.tracks.map { it.playlistKey }
        val orderedKeys = listOf(playlistKeys[1], playlistKeys[2], playlistKeys[0])

        val (from, to) = checkNotNull(playlistMoveFor(playlistKeys, orderedKeys, playlistKeys[0]))
        val updated = playlist.moveTrack(from, to)

        assertEquals(orderedKeys, updated.tracks.map { it.playlistKey })
        assertEquals(track("two"), updated.currentTrack())
    }

    @Test
    fun withoutDuplicateTracksKeepsTheCurrentEntry() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("one", title = "Migrated")),
            currentIndex = 2
        )

        val updated = playlist.withoutDuplicateTracks()

        assertEquals(listOf(track("two"), track("one", title = "Migrated")), updated.tracks)
        assertEquals(1, updated.currentIndex)
    }

    @Test
    fun withoutDuplicateTracksKeepsTheResumeEntryThenTheEarliest() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two"), track("one", title = "Later"), track("two")),
            currentIndex = -1,
            resumeIndex = 2
        )

        val updated = playlist.withoutDuplicateTracks()

        assertEquals(listOf(track("two"), track("one", title = "Later")), updated.tracks)
        assertEquals(track("one", title = "Later"), updated.resumeTrack())
    }

    @Test
    fun restoredSavedPlaylistStateCollapsesDuplicateEntries() {
        val saved = SavedPlaylist(
            tracks = listOf(track("one"), track("two"), track("one")).map { it.toSavedPlaylistTrack() },
            lastIndex = 1
        )

        val restored = restoredSavedPlaylistState(saved, AppMode.Server, emptyList())

        assertEquals(listOf(track("one"), track("two")), restored.tracks)
        assertEquals(track("two"), restored.resumeTrack())
    }

    @Test
    fun inactivePlaylistCanRemoveAnyTrackAndPersistsRemainingTuning() {
        val first = track("first", tuningParams = "jb=1")
        val second = track("second", tuningParams = "thresh=9")
        val third = track("third", tuningParams = "am=lofi")
        val playlist = JukeboxPlaylistState(
            tracks = listOf(first, second, third),
            currentIndex = -1
        )

        val updated = playlist.removeTrackAt(1)

        assertEquals(listOf(first, third), updated.tracks)
        assertEquals(-1, updated.currentIndex)
        assertEquals("am=lofi", updated.tracks[1].tuningParams)
    }

    @Test
    fun savedPlaylistMappingKeepsTuningParams() {
        val track = track("favorite", tuningParams = "jb=1&thresh=7")

        val restored = track.toSavedPlaylistTrack().toPlaylistTrack()

        assertEquals(track, restored)
    }

    @Test
    fun playablePlaylistTracksFilterByModeAndLocalCache() {
        val server = track("server", PlaylistTrackType.Server)
        val cached = track("cached", PlaylistTrackType.LocalCached)
        val missing = track("missing", PlaylistTrackType.LocalCached)
        val tracks = listOf(server, cached, missing)

        assertEquals(listOf(server), playablePlaylistTracks(tracks, AppMode.Server, emptyList()))
        assertEquals(
            listOf(cached),
            playablePlaylistTracks(
                tracks = tracks,
                appMode = AppMode.Local,
                localCachedTracks = listOf(
                    LocalCachedTrack(
                        localId = "cached",
                        title = "Cached",
                        artist = null,
                        sourceUri = "content://cached",
                        durationSeconds = null
                    )
                )
            )
        )
    }

    @Test
    fun serverPlaylistTrackAcceptsYoutubeSourceIdFromFavorites() {
        // Regression: favorites pass their uniqueSongId (which may be an 11-char
        // YouTube source id) into the playlist conversion. It must not be rejected.
        val youtubeId = "dQw4w9WgXcQ"

        val playlistTrack = serverPlaylistTrack(
            trackId = youtubeId,
            title = "Never Gonna Give You Up",
            artist = "Rick Astley",
            tuningParams = "jb=1"
        )

        assertEquals(
            PlaylistTrack(
                id = youtubeId,
                type = PlaylistTrackType.Server,
                title = "Never Gonna Give You Up",
                artist = "Rick Astley",
                tuningParams = "jb=1"
            ),
            playlistTrack
        )
    }

    @Test
    fun serverPlaylistTrackAcceptsCanonicalJobId() {
        val jobId = "a3f3c0dc73c6476c9db95c227f9206f2"

        val playlistTrack = serverPlaylistTrack(
            trackId = jobId,
            title = "Track",
            artist = "Artist",
            tuningParams = null
        )

        assertEquals(jobId, playlistTrack?.id)
        assertEquals(PlaylistTrackType.Server, playlistTrack?.type)
    }

    @Test
    fun serverPlaylistTrackTrimsAndNullsBlankMetadata() {
        val playlistTrack = serverPlaylistTrack(
            trackId = "  dQw4w9WgXcQ  ",
            title = "   ",
            artist = "",
            tuningParams = "  "
        )

        assertEquals("dQw4w9WgXcQ", playlistTrack?.id)
        assertNull(playlistTrack?.title)
        assertNull(playlistTrack?.artist)
        assertNull(playlistTrack?.tuningParams)
    }

    @Test
    fun serverPlaylistTrackRejectsUnparseableId() {
        assertNull(serverPlaylistTrack("not-a-real-id", "Title", "Artist", null))
        assertNull(serverPlaylistTrack("   ", "Title", "Artist", null))
    }

    @Test
    fun serverPlaylistTrackCarriesPlayMode() {
        val autocanonized = serverPlaylistTrack(
            "dQw4w9WgXcQ",
            "Track",
            "Artist",
            tuningParams = null,
            playMode = FavoritePlayMode.Autocanonizer
        )
        val jukebox = serverPlaylistTrack("dQw4w9WgXcQ", "Track", "Artist", tuningParams = null)

        assertEquals(FavoritePlayMode.Autocanonizer, autocanonized?.playMode)
        assertNull(jukebox?.playMode)
    }

    @Test
    fun savedPlaylistTrackRoundTripPreservesPlayMode() {
        val original = track("dQw4w9WgXcQ", playMode = FavoritePlayMode.Autocanonizer)

        val restored = original.toSavedPlaylistTrack().toPlaylistTrack()

        assertEquals(FavoritePlayMode.Autocanonizer, restored?.playMode)
    }

    @Test
    fun withCurrentTrackSettingsWritesOnlyTheCurrentEntry() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("first"), track("second"), track("third")),
            currentIndex = 1
        )

        val updated = playlist.withCurrentTrackSettings(
            trackId = "second",
            type = PlaylistTrackType.Server,
            tuningParams = "jb=1&thresh=7",
            playMode = FavoritePlayMode.Autocanonizer
        )

        assertEquals("jb=1&thresh=7", updated.tracks[1].tuningParams)
        assertEquals(FavoritePlayMode.Autocanonizer, updated.tracks[1].playMode)
        assertEquals(playlist.tracks[0], updated.tracks[0])
        assertEquals(playlist.tracks[2], updated.tracks[2])
        assertEquals(1, updated.currentIndex)
    }

    @Test
    fun currentPlaylistServerTrackTuningParamsReadsOnlyTheLoadedEntry() {
        val jobId = "a3f3c0dc73c6476c9db95c227f9206f2"
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("other", tuningParams = "jb=1"), track(jobId, tuningParams = "am=swing")),
            currentIndex = 1
        )
        val loaded = UiState(
            appMode = AppMode.Server,
            playback = PlaybackState(lastJobId = jobId, audioLoaded = true, analysisLoaded = true),
            playlist = playlist
        )

        assertEquals("am=swing", currentPlaylistServerTrackTuningParams(loaded))
        assertNull(currentPlaylistServerTrackTuningParams(loaded.copy(playlist = playlist.copy(currentIndex = 0))))
        assertNull(currentPlaylistServerTrackTuningParams(loaded.copy(playlist = playlist.deactivate())))
        assertNull(currentPlaylistServerTrackTuningParams(loaded.copy(appMode = AppMode.Local)))
    }

    @Test
    fun withCurrentTrackSettingsClearsTuning() {
        // The metadata merge can only add tuning, so a reset back to defaults has to
        // clear the entry through this path.
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two", tuningParams = "jb=1")),
            currentIndex = 1
        )

        val updated = playlist.withCurrentTrackSettings(
            trackId = "two",
            type = PlaylistTrackType.Server,
            tuningParams = null,
            playMode = null
        )

        assertNull(updated.tracks[1].tuningParams)
    }

    @Test
    fun withCurrentTrackSettingsDemotesAutocanonizerToJukebox() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(
                track("one"),
                track("two", playMode = FavoritePlayMode.Autocanonizer)
            ),
            currentIndex = 1
        )

        val updated = playlist.withCurrentTrackSettings(
            trackId = "two",
            type = PlaylistTrackType.Server,
            tuningParams = null,
            playMode = null
        )

        assertNull(updated.tracks[1].playMode)
    }

    @Test
    fun withCurrentTrackSettingsIgnoresBlankTuningParams() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 1
        )

        val updated = playlist.withCurrentTrackSettings(
            trackId = "  two  ",
            type = PlaylistTrackType.Server,
            tuningParams = "   ",
            playMode = null
        )

        assertEquals(playlist, updated)
    }

    @Test
    fun withCurrentTrackSettingsSkipsMismatchedTrack() {
        // The window during a playlist skip: the entry has already advanced while
        // playback still reports the outgoing track.
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 1
        )

        val otherTrack = playlist.withCurrentTrackSettings(
            trackId = "one",
            type = PlaylistTrackType.Server,
            tuningParams = "jb=1",
            playMode = null
        )
        val otherType = playlist.withCurrentTrackSettings(
            trackId = "two",
            type = PlaylistTrackType.LocalCached,
            tuningParams = "jb=1",
            playMode = null
        )

        assertEquals(playlist, otherTrack)
        assertEquals(playlist, otherType)
    }

    @Test
    fun withCurrentTrackSettingsSkipsInactivePlaylist() {
        val saved = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = -1
        )

        val updated = saved.withCurrentTrackSettings(
            trackId = "one",
            type = PlaylistTrackType.Server,
            tuningParams = "jb=1",
            playMode = null
        )

        assertEquals(saved, updated)
        assertEquals(
            JukeboxPlaylistState(),
            JukeboxPlaylistState().withCurrentTrackSettings(
                trackId = "one",
                type = PlaylistTrackType.Server,
                tuningParams = "jb=1",
                playMode = null
            )
        )
    }

    @Test
    fun withCurrentTrackSettingsSurvivesTheNextStableLoad() {
        // replaceCurrentTrackWith runs again on every load and must not revert the
        // captured tuning when the incoming track carries none.
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 1
        ).withCurrentTrackSettings(
            trackId = "two",
            type = PlaylistTrackType.Server,
            tuningParams = "jb=1",
            playMode = null
        )

        val reloaded = playlist.replaceCurrentTrackWith(track("two", tuningParams = null))

        assertEquals("jb=1", reloaded.tracks[1].tuningParams)
    }

    @Test
    fun capturedSettingsRoundTripThroughSavedPlaylist() {
        val captured = JukeboxPlaylistState(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 1
        ).withCurrentTrackSettings(
            trackId = "two",
            type = PlaylistTrackType.Server,
            tuningParams = "am=nightcore&ai=60",
            playMode = FavoritePlayMode.Autocanonizer
        )

        val restored = captured.tracks.map { it.toSavedPlaylistTrack().toPlaylistTrack() }

        assertEquals(captured.tracks, restored)
    }

    @Test
    fun addRefusalsWithoutATrackCoverOnlyTheChecksForAnyTrack() {
        val playlist = initializePlaylist(track("current"), track("next"))
        val full = JukeboxPlaylistState(tracks = (1..MAX_PLAYLIST_TRACKS).map { track("t$it") }, currentIndex = 0)

        assertEquals(PlaylistAddRefusal.LoadTrackFirst, playlistAddRefusal(JukeboxPlaylistState(), null, null))
        assertEquals(PlaylistAddRefusal.LoadTrackFirst, playlistAddRefusal(playlist.deactivate(), null, null))
        assertEquals(PlaylistAddRefusal.Full, playlistAddRefusal(full, null, null))
        assertNull(playlistAddRefusal(playlist, null, null))
        assertNull(playlistAddRefusal(JukeboxPlaylistState(), track("current"), null))
    }

    @Test
    fun addRefusalsForATrackReportADuplicateBeforeAFullPlaylist() {
        val full = JukeboxPlaylistState(tracks = (1..MAX_PLAYLIST_TRACKS).map { track("t$it") }, currentIndex = 0)

        assertEquals(PlaylistAddRefusal.AlreadyAdded, playlistAddRefusal(full, null, track("t2")))
        assertEquals(PlaylistAddRefusal.Full, playlistAddRefusal(full, null, track("new")))
        assertEquals(
            PlaylistAddRefusal.AlreadyAdded,
            playlistAddRefusal(JukeboxPlaylistState(), track("current"), track("current"))
        )
        assertNull(playlistAddRefusal(JukeboxPlaylistState(), track("current"), track("new")))
    }

    @Test
    fun replacedTrackNamesTheCurrentEntryOfAnActivePlaylist() {
        val playlist = initializePlaylist(track("current"), track("next"))

        assertEquals("current", playlist.replacedTrackOrNull(track("other"), emptySet())?.title)
        assertNull(playlist.replacedTrackOrNull(track("current"), emptySet()))
        assertNull(playlist.deactivate().replacedTrackOrNull(track("other"), emptySet()))
        assertNull(singleTrackPlaylist(track("current")).replacedTrackOrNull(track("other"), emptySet()))
    }

    @Test
    fun replacedTrackIgnoresTheSameSongLoadedByAnotherId() {
        val playlist = initializePlaylist(track("job-current"), track("next"))

        val replaced = playlist.replacedTrackOrNull(track("source-current"), setOf("job-current", "source-current"))

        assertNull(replaced)
    }

    @Test
    fun currentEntryCanBePickedAgainOnlyAfterAFailedLoad() {
        val playlist = initializePlaylist(track("current"), track("next"))

        assertFalse(playlist.canSelectTrackAt(0, allAvailable))
        assertTrue(playlist.canSelectTrackAt(0, allAvailable, currentEntryFailed = true))
        assertTrue(playlist.canSelectTrackAt(1, allAvailable))
    }

    @Test
    fun sourceJobTuningComesFromTheJobEntryThenThePickThenTheFavorite() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val videoId = "dQw4w9WgXcQ"
        val favorites = listOf(FavoriteTrack(jobId, "Song", "Artist", tuningParams = "thresh=20"))

        assertEquals("jb=1", sourceJobTuning(track(jobId, tuningParams = "jb=1"), "bl=10", favorites, jobId, videoId))
        assertNull(sourceJobTuning(track(jobId), "bl=10", favorites, jobId, videoId))
        assertEquals("bl=10", sourceJobTuning(null, "bl=10", favorites, jobId, videoId))
        assertEquals("thresh=20", sourceJobTuning(null, null, favorites, jobId, videoId))
        assertNull(sourceJobTuning(null, null, emptyList(), jobId, videoId))
    }

    @Test
    fun replaceCurrentTrackWithAnEntryElsewhereTakesThePickedTuning() {
        val playlist = JukeboxPlaylistState(
            tracks = listOf(track("A"), track("B", tuningParams = "jb=1")),
            currentIndex = 0
        )

        val updated = playlist.replaceCurrentTrackWith(track("B", tuningParams = "thresh=20"))

        assertEquals(listOf(track("B", tuningParams = "thresh=20")), updated.tracks)
    }

    @Test
    fun migratedEntryTakesTheSettingsOfTheEntryForTheSameJob() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val videoId = "dQw4w9WgXcQ"
        val playlist = JukeboxPlaylistState(
            tracks = listOf(
                track(jobId, tuningParams = "jb=1", playMode = FavoritePlayMode.Autocanonizer),
                track(videoId)
            ),
            currentIndex = 1
        )

        val migrated = playlist.withServerTrackIdMigrated(videoId, jobId, "Spotify Song", "Spotify Artist", null)

        assertEquals(1, migrated.tracks.size)
        assertEquals(0, migrated.currentIndex)
        val merged = migrated.tracks.single()
        assertEquals(jobId, merged.id)
        assertEquals("jb=1", merged.tuningParams)
        assertEquals(FavoritePlayMode.Autocanonizer, merged.playMode)
        assertEquals("Spotify Song", merged.title)
    }

    @Test
    fun migratedEntryKeepsItsOwnSettingsWithoutAnEntryForTheJob() {
        val jobId = "0123456789abcdef0123456789abcdef"
        val videoId = "dQw4w9WgXcQ"
        val playlist = initializePlaylist(
            track("other"),
            track(videoId, tuningParams = "jb=2", playMode = FavoritePlayMode.Autocanonizer)
        )

        val migrated = playlist.withServerTrackIdMigrated(videoId, jobId, null, null, null).tracks[1]

        assertEquals(jobId, migrated.id)
        assertEquals("jb=2", migrated.tuningParams)
        assertEquals(FavoritePlayMode.Autocanonizer, migrated.playMode)
    }

    private fun track(
        id: String,
        type: PlaylistTrackType = PlaylistTrackType.Server,
        tuningParams: String? = null,
        title: String? = id,
        artist: String? = "Artist",
        playMode: FavoritePlayMode? = null
    ): PlaylistTrack {
        return PlaylistTrack(
            id = id,
            type = type,
            title = title,
            artist = artist,
            tuningParams = tuningParams,
            playMode = playMode
        )
    }
}
