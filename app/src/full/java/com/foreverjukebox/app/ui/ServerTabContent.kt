package com.foreverjukebox.app.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import coil3.compose.setSingletonImageLoaderFactory
import com.foreverjukebox.app.data.TOP_SONGS_LIMIT

@Composable
fun ServerTabContent(
    tabId: TabId,
    state: UiState,
    viewModel: MainViewModel
) {
    // Route Coil's remote image loads (album art, YouTube thumbnails) through the cleartext guard.
    // setSafe under the hood, so this is idempotent across recompositions and runs before the
    // AsyncImage children in the Search tab compose. AsyncImage is only used within this subtree.
    setSingletonImageLoaderFactory(::guardedImageLoader)
    val context = LocalContext.current
    when (tabId) {
        TabId.Top -> TopSongsPanel(
            items = state.search.topSongs,
            trendingItems = state.search.trendingSongs,
            recentItems = state.search.recentSongs,
            favorites = state.favorites,
            offline = state.offline,
            // Keyed on the fields it reads, so the rows skip recomposition on playback ticks.
            isTrackAvailable = remember(state.appMode, state.offline, state.serverTrackCache) {
                { id: String -> state.isServerTrackAvailable(id) }
            },
            onRetryConnection = viewModel::retryServerConnection,
            loading = state.search.topSongsLoading,
            topSongsErrorMessage = state.search.topSongsErrorMessage?.resolve(),
            trendingLoading = state.search.trendingSongsLoading,
            trendingErrorMessage = state.search.trendingSongsErrorMessage?.resolve(),
            recentLoading = state.search.recentSongsLoading,
            recentErrorMessage = state.search.recentSongsErrorMessage?.resolve(),
            favoritesLoading = state.favoritesSyncLoading,
            topSongsLimit = TOP_SONGS_LIMIT,
            maxFavorites = state.maxFavorites,
            activeTab = state.topSongsTab,
            onTabSelected = viewModel::setTopSongsTab,
            onRefreshTopSongs = viewModel::refreshTopSongs,
            onRefreshTrendingSongs = viewModel::refreshTrendingSongs,
            onRefreshRecentSongs = viewModel::refreshRecentSongs,
            onRefreshFavorites = viewModel::refreshFavoritesFromSync,
            onSelect = { id, title, artist, tuningParams ->
                viewModel.selectServerPlaylistTrack(id, title, artist, tuningParams)
            },
            onLongSelect = { id, title, artist, tuningParams ->
                viewModel.addServerTrackToPlaylist(id, title, artist, tuningParams)
            },
            onFavoriteSelect = { id, title, artist, tuningParams, playMode ->
                viewModel.selectFavoriteTrack(id, title, artist, tuningParams, playMode)
            },
            onFavoriteLongSelect = { id, title, artist, tuningParams, playMode ->
                viewModel.addFavoriteTrackToPlaylist(id, title, artist, tuningParams, playMode)
            },
            onRemoveFavorite = viewModel::removeFavorite,
            favoritesSortKey = state.favoritesSortKey,
            favoritesSortDirection = state.favoritesSortDirection,
            onFavoritesSortChange = viewModel::setFavoritesSort,
            favoritesSyncCode = state.favoritesSyncCode,
            allowFavoritesSync = state.allowFavoritesSync,
            onCreateSync = viewModel::createFavoritesSyncCode,
            onFetchSync = viewModel::fetchFavoritesPreview,
            onApplySync = viewModel::applyFavoritesSync
        )
        TabId.Search -> SearchPanel(
            state = state,
            onRetryConnection = viewModel::retryServerConnection,
            onSearch = viewModel::runSpotifySearch,
            onSpotifySelect = viewModel::selectSpotifyTrack,
            onYoutubeSelect = viewModel::selectYoutubeTrack,
            onOpenYoutube = { videoId ->
                runCatching {
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        youtubeWatchUrl(videoId).toUri()
                    )
                    context.startActivity(intent)
                }
            },
            onSelectPanelTab = viewModel::setSearchPanelTab,
            onSubmitUrl = viewModel::submitTrackUrl,
            onClearUrlError = viewModel::clearUrlErrorMessage,
            onUploadFile = viewModel::uploadTrackFile
        )
        TabId.Input,
        TabId.Play,
        TabId.Faq -> Unit
    }
}
