package com.foreverjukebox.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchResultAddPlanTest {
    private val jobId = "0123456789abcdef0123456789abcdef"

    @Test
    fun resultWithAJobIsAddedByItsJobId() {
        val plan = searchResultAddPlan(
            RemoteMusicSearchItem(name = "Song", artist = "Artist", duration = 200.0, jobId = jobId)
        )

        val track = (plan as SearchResultAddPlan.Add).track
        assertEquals(jobId, track.id)
        assertEquals("Song", track.title)
        assertEquals("Artist", track.artist)
    }

    @Test
    fun resultWithoutAJobOpensTheYoutubeMatches() {
        val plan = searchResultAddPlan(RemoteMusicSearchItem(name = "Song", artist = "Artist", duration = 200.0))

        assertEquals(SearchResultAddPlan.ShowMatches("Song", "Artist", 200.0), plan)
    }

    @Test
    fun resultWithoutANameOrADurationHasNoPlan() {
        assertNull(searchResultAddPlan(RemoteMusicSearchItem(name = " ", jobId = jobId)))
        assertNull(searchResultAddPlan(RemoteMusicSearchItem(name = "Song", artist = "Artist")))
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
