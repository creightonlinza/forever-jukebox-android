package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AppMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerTrackAvailabilityTest {
    private val cache = ServerTrackCacheSnapshot(cachedJobIds = setOf("job"), sourceIdToJobId = mapOf("yt" to "job"))

    @Test
    fun offlineServerModeAllowsOnlyCachedTracks() {
        val state = UiState(appMode = AppMode.Server, offline = true, serverTrackCache = cache)

        assertTrue(state.isServerTrackAvailable("job"))
        assertTrue(state.isServerTrackAvailable("yt"))
        assertFalse(state.isServerTrackAvailable("other"))
        assertTrue(state.isPlaylistTrackAvailable(PlaylistTrack("local", PlaylistTrackType.LocalCached, null, null)))
        assertFalse(state.isPlaylistTrackAvailable(PlaylistTrack("other", PlaylistTrackType.Server, null, null)))
    }

    @Test
    fun onlineOrLocalModeAllowsEveryTrack() {
        assertTrue(UiState(appMode = AppMode.Server, serverTrackCache = cache).isServerTrackAvailable("other"))
        assertTrue(UiState(appMode = AppMode.Local, offline = true).isServerTrackAvailable("other"))
    }
}
