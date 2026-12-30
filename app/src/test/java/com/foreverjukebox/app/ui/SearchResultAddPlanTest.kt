package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchResultAddPlanTest {
    private val jobId = "0123456789abcdef0123456789abcdef"

    @Test
    fun resultWithAJobIsAddedByItsJobId() {
        val plan = searchResultAddPlan(
            RemoteMusicSearchItem(name = "Song", artist = "Artist", duration = 200.0, jobId = jobId),
            emptyList()
        )

        val track = (plan as SearchResultAddPlan.Add).track
        assertEquals(jobId, track.id)
        assertEquals("Song", track.title)
        assertEquals("Artist", track.artist)
        assertNull(track.tuningParams)
    }

    @Test
    fun resultWithAJobIsAddedWithTheFavoriteTuningButNotItsMode() {
        val favorite = FavoriteTrack(
            uniqueSongId = jobId,
            title = "Song",
            artist = "Artist",
            tuningParams = "jb=1&am=swing",
            playMode = FavoritePlayMode.Autocanonizer
        )
        val plan = searchResultAddPlan(RemoteMusicSearchItem(name = "Song", jobId = jobId), listOf(favorite))

        val track = (plan as SearchResultAddPlan.Add).track
        assertEquals("jb=1&am=swing", track.tuningParams)
        assertNull(track.playMode)
    }

    @Test
    fun resultWithoutAJobOpensTheYoutubeMatches() {
        val plan = searchResultAddPlan(
            RemoteMusicSearchItem(name = "Song", artist = "Artist", duration = 200.0),
            emptyList()
        )

        assertEquals(SearchResultAddPlan.ShowMatches("Song", "Artist", 200.0), plan)
    }

    @Test
    fun resultWithoutANameOrADurationHasNoPlan() {
        assertNull(searchResultAddPlan(RemoteMusicSearchItem(name = " ", jobId = jobId), emptyList()))
        assertNull(searchResultAddPlan(RemoteMusicSearchItem(name = "Song", artist = "Artist"), emptyList()))
    }

    @Test
    fun youtubeMatchIsStoredWithTheSpotifyTitleAndArtist() {
        val track = searchVideoPlaylistTrack(
            RemoteVideoSearchItem(id = "dQw4w9WgXcQ", title = "Official Video"),
            SearchState(pendingTrackName = "Song", pendingTrackArtist = "Artist")
        )

        assertEquals("dQw4w9WgXcQ", track?.id)
        assertEquals("Song", track?.title)
        assertEquals("Artist", track?.artist)
    }
}
