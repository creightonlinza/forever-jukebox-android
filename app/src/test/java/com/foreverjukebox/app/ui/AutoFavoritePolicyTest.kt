package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.FavoriteTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoFavoritePolicyTest {

    private val jobId = "a".repeat(32)
    private val otherJobId = "b".repeat(32)

    private fun loadedState(
        favorites: List<FavoriteTrack> = emptyList(),
        maxFavorites: Int = 150,
        trackTitle: String? = "Uploaded Song",
        trackArtist: String? = "Some Artist"
    ): UiState {
        return UiState(
            favorites = favorites,
            maxFavorites = maxFavorites,
            playback = PlaybackState(
                trackTitle = trackTitle,
                trackArtist = trackArtist,
                trackDurationSeconds = 123.5,
                lastJobId = jobId
            )
        )
    }

    private fun autoFavorite(
        state: UiState,
        responseJobId: String? = jobId,
        pendingJobId: String? = jobId,
        engineTuningParams: () -> String? = { null }
    ): FavoriteTrack? {
        return autoFavoriteForUserSuppliedTrack(
            state = state,
            responseJobId = responseJobId,
            pendingJobId = pendingJobId,
            engineTuningParams = engineTuningParams
        )
    }

    @Test
    fun addsFavoriteWhenPendingMatchesResponseJob() {
        val favorite = autoFavorite(loadedState())

        assertEquals(jobId, favorite?.jobId)
        assertEquals("Uploaded Song", favorite?.title)
        assertEquals("Some Artist", favorite?.artist)
        assertEquals(123.5, favorite?.duration)
        assertNull(favorite?.playMode)
    }

    @Test
    fun skipsWhenPendingIsAbsentOrMismatched() {
        assertNull(autoFavorite(loadedState(), pendingJobId = null))
        assertNull(autoFavorite(loadedState(), pendingJobId = otherJobId))
        assertNull(autoFavorite(loadedState(), responseJobId = null))
    }

    @Test
    fun skipsWhenTrackAlreadyFavoritedByJobId() {
        val state = loadedState(
            favorites = listOf(
                FavoriteTrack(jobId = jobId, title = "Existing", artist = "")
            )
        )

        assertNull(autoFavorite(state))
    }

    @Test
    fun skipsSilentlyAtFavoritesLimit() {
        val state = loadedState(
            favorites = listOf(
                FavoriteTrack(jobId = otherJobId, title = "Other", artist = "")
            ),
            maxFavorites = 1
        )

        assertNull(autoFavorite(state))
    }

    @Test
    fun capturesTheEngineTuning() {
        assertEquals("sl=2", autoFavorite(loadedState(), engineTuningParams = { "sl=2" })?.tuningParams)
    }

    @Test
    fun keepsBlankTitleAndArtistBlank() {
        val favorite = autoFavorite(loadedState(trackTitle = "  ", trackArtist = null))

        assertEquals("", favorite?.title)
        assertEquals("", favorite?.artist)
    }
}
