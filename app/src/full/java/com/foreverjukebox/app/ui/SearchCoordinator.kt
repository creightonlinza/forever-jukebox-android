package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.TOP_SONGS_LIMIT
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class SavedFeed(val server: String, val items: List<RemoteSongItem>)

private val feedJson = Json { ignoreUnknownKeys = true }

class SearchCoordinator(
    private val scope: CoroutineScope,
    private val serverGateway: ServerGateway,
    private val getState: () -> UiState,
    private val updateSearchState: ((SearchState) -> SearchState) -> Unit,
    private val setSearchQuery: (String) -> Unit,
    private val logError: (String, Throwable) -> Unit,
    // The last answer of each feed is saved here, so the lists show with no server.
    private val feedCacheDir: File? = null
) : RemoteSearchController {
    private enum class SongsFeed {
        Top,
        Recent,
        Trending
    }

    private var refreshSongsJob: Job? = null
    private var topSongsRefreshJob: Job? = null
    private var recentSongsRefreshJob: Job? = null
    private var trendingSongsRefreshJob: Job? = null
    private var spotifySearchJob: Job? = null
    private var videoMatchesJob: Job? = null
    private var requestGeneration = 0L
    private var topSongsLoaded = false
    private var trendingSongsLoaded = false
    private var recentSongsLoaded = false

    override fun resetRuntimeState() {
        requestGeneration += 1
        cancelAllJobs()
        topSongsLoaded = false
        trendingSongsLoaded = false
        recentSongsLoaded = false
    }

    override fun onTopSongsTabSelected(tab: TopSongsTab) {
        when (tab) {
            TopSongsTab.TopSongs -> scheduleSongsRefresh(SongsFeed.Top)
            TopSongsTab.Recent -> scheduleSongsRefresh(SongsFeed.Recent)
            TopSongsTab.Trending -> scheduleSongsRefresh(SongsFeed.Trending)
            TopSongsTab.Favorites -> Unit
        }
    }

    override fun maybeRefreshForState(currentState: UiState) {
        if (currentState.activeTab != TabId.Top || currentState.baseUrl.isBlank()) {
            return
        }
        if (!topSongsLoaded) {
            refreshSongs(SongsFeed.Top)
        }
        if (currentState.topSongsTab == TopSongsTab.Trending && !trendingSongsLoaded) {
            refreshSongs(SongsFeed.Trending)
        }
        if (currentState.topSongsTab == TopSongsTab.Recent && !recentSongsLoaded) {
            refreshSongs(SongsFeed.Recent)
        }
    }

    override fun refreshTopSongs() {
        refreshSongs(SongsFeed.Top)
    }

    override fun refreshRecentSongs() {
        refreshSongs(SongsFeed.Recent)
    }

    override fun refreshTrendingSongs() {
        refreshSongs(SongsFeed.Trending)
    }

    override fun runSpotifySearch(query: String) {
        val baseUrl = getState().baseUrl.trim()
        if (baseUrl.isBlank()) return
        if (getState().search.spotifyLoading) return
        val generation = requestGeneration
        setSearchQuery(query)
        updateSearchState {
            it.copy(
                videoMatches = emptyList(),
                pendingTrackName = null,
                pendingTrackArtist = null,
                spotifyResults = emptyList(),
                spotifyLoading = true
            )
        }
        spotifySearchJob?.cancel()
        spotifySearchJob = scope.launch {
            try {
                val items = serverGateway.searchMusic(baseUrl, query)
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                updateSearchState { it.copy(spotifyResults = items) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IOException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("Spotify search failed", error)
                updateSearchState { it.copy(spotifyResults = emptyList()) }
            } catch (error: IllegalArgumentException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("Spotify search failed", error)
                updateSearchState { it.copy(spotifyResults = emptyList()) }
            } catch (error: IllegalStateException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("Spotify search failed", error)
                updateSearchState { it.copy(spotifyResults = emptyList()) }
            } finally {
                if (isRequestCurrent(generation, baseUrl)) {
                    updateSearchState { it.copy(spotifyLoading = false) }
                }
            }
        }
    }

    override fun fetchYoutubeMatches(name: String, artist: String, duration: Double) {
        val baseUrl = getState().baseUrl.trim()
        if (baseUrl.isBlank()) return
        val generation = requestGeneration
        val query = if (artist.isNotBlank()) "$artist - $name" else name
        updateSearchState {
            it.copy(
                pendingTrackName = name,
                pendingTrackArtist = artist,
                spotifyResults = emptyList(),
                videoMatches = emptyList(),
                youtubeLoading = true
            )
        }
        videoMatchesJob?.cancel()
        videoMatchesJob = scope.launch {
            try {
                val items = serverGateway.searchVideos(baseUrl, query, duration)
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                updateSearchState { it.copy(videoMatches = items) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IOException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("YouTube match search failed", error)
                updateSearchState { it.copy(videoMatches = emptyList()) }
            } catch (error: IllegalArgumentException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("YouTube match search failed", error)
                updateSearchState { it.copy(videoMatches = emptyList()) }
            } catch (error: IllegalStateException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("YouTube match search failed", error)
                updateSearchState { it.copy(videoMatches = emptyList()) }
            } finally {
                if (isRequestCurrent(generation, baseUrl)) {
                    updateSearchState { it.copy(youtubeLoading = false) }
                }
            }
        }
    }

    private fun scheduleSongsRefresh(feed: SongsFeed) {
        val baseUrl = getState().baseUrl.trim()
        if (baseUrl.isBlank() || isFeedLoaded(feed)) return
        val generation = requestGeneration
        refreshSongsJob?.cancel()
        refreshSongsJob = scope.launch {
            delay(250)
            if (!isRequestCurrent(generation, baseUrl)) {
                return@launch
            }
            refreshSongs(feed)
        }
    }

    private fun refreshSongs(feed: SongsFeed) {
        val baseUrl = getState().baseUrl.trim()
        if (baseUrl.isBlank()) return
        val generation = requestGeneration
        currentFeedJob(feed)?.cancel()
        var feedJob: Job? = null
        feedJob = scope.launch {
            if (!isRequestCurrent(generation, baseUrl)) {
                return@launch
            }
            updateSearchState { search ->
                setFeedErrorMessage(
                    search = setFeedLoading(search, feed, true),
                    feed = feed,
                    errorMessage = null
                )
            }
            if (feedItems(getState().search, feed).isEmpty()) {
                val saved = readSavedFeed(feed, baseUrl)
                if (saved.isNotEmpty() && isRequestCurrent(generation, baseUrl)) {
                    updateSearchState { setFeedItems(it, feed, saved) }
                }
            }
            try {
                val items = fetchSongs(feed, baseUrl)
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                markFeedLoaded(feed)
                updateSearchState { search ->
                    setFeedErrorMessage(
                        search = setFeedItems(search, feed, items),
                        feed = feed,
                        errorMessage = null
                    )
                }
                saveFeed(feed, baseUrl, items)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IOException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("Song refresh failed for $feed", error)
                updateSearchState { setFeedErrorMessage(it, feed, ErrorDisplay.LOADING_FAILED) }
            } catch (error: IllegalArgumentException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("Song refresh failed for $feed", error)
                updateSearchState { setFeedErrorMessage(it, feed, ErrorDisplay.LOADING_FAILED) }
            } catch (error: IllegalStateException) {
                if (!isRequestCurrent(generation, baseUrl)) {
                    return@launch
                }
                logError("Song refresh failed for $feed", error)
                updateSearchState { setFeedErrorMessage(it, feed, ErrorDisplay.LOADING_FAILED) }
            } finally {
                if (isRequestCurrent(generation, baseUrl)) {
                    updateSearchState { setFeedLoading(it, feed, false) }
                }
                if (currentFeedJob(feed) === feedJob) {
                    setFeedJob(feed, null)
                }
            }
        }
        setFeedJob(feed, feedJob)
    }

    private suspend fun fetchSongs(feed: SongsFeed, baseUrl: String): List<RemoteSongItem> {
        return when (feed) {
            SongsFeed.Top -> serverGateway.fetchTopSongs(baseUrl, TOP_SONGS_LIMIT)
            SongsFeed.Recent -> serverGateway.fetchRecentSongs(baseUrl, TOP_SONGS_LIMIT)
            SongsFeed.Trending -> serverGateway.fetchTrendingSongs(baseUrl)
        }
    }

    private fun savedFeedFile(feed: SongsFeed): File? =
        feedCacheDir?.let { File(it, "feed-${feed.name.lowercase()}.json") }

    private suspend fun readSavedFeed(feed: SongsFeed, baseUrl: String): List<RemoteSongItem> {
        val file = savedFeedFile(feed) ?: return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { feedJson.decodeFromString<SavedFeed>(file.readText()) }.getOrNull()
        }?.takeIf { it.server == normalizedBaseUrlForComparison(baseUrl) }?.items.orEmpty()
    }

    private suspend fun saveFeed(feed: SongsFeed, baseUrl: String, items: List<RemoteSongItem>) {
        val file = savedFeedFile(feed) ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(feedJson.encodeToString(SavedFeed(normalizedBaseUrlForComparison(baseUrl), items)))
            }
        }
    }

    private fun feedItems(search: SearchState, feed: SongsFeed): List<RemoteSongItem> = when (feed) {
        SongsFeed.Top -> search.topSongs
        SongsFeed.Recent -> search.recentSongs
        SongsFeed.Trending -> search.trendingSongs
    }

    private fun setFeedLoading(search: SearchState, feed: SongsFeed, loading: Boolean): SearchState {
        return when (feed) {
            SongsFeed.Top -> search.copy(topSongsLoading = loading)
            SongsFeed.Recent -> search.copy(recentSongsLoading = loading)
            SongsFeed.Trending -> search.copy(trendingSongsLoading = loading)
        }
    }

    private fun setFeedItems(
        search: SearchState,
        feed: SongsFeed,
        items: List<RemoteSongItem>
    ): SearchState {
        return when (feed) {
            SongsFeed.Top -> search.copy(topSongs = items)
            SongsFeed.Recent -> search.copy(recentSongs = items)
            SongsFeed.Trending -> search.copy(trendingSongs = items)
        }
    }

    private fun setFeedErrorMessage(
        search: SearchState,
        feed: SongsFeed,
        errorMessage: UiText?
    ): SearchState {
        return when (feed) {
            SongsFeed.Top -> search.copy(topSongsErrorMessage = errorMessage)
            SongsFeed.Recent -> search.copy(recentSongsErrorMessage = errorMessage)
            SongsFeed.Trending -> search.copy(trendingSongsErrorMessage = errorMessage)
        }
    }

    private fun isFeedLoaded(feed: SongsFeed): Boolean {
        return when (feed) {
            SongsFeed.Top -> topSongsLoaded
            SongsFeed.Recent -> recentSongsLoaded
            SongsFeed.Trending -> trendingSongsLoaded
        }
    }

    private fun markFeedLoaded(feed: SongsFeed) {
        when (feed) {
            SongsFeed.Top -> topSongsLoaded = true
            SongsFeed.Recent -> recentSongsLoaded = true
            SongsFeed.Trending -> trendingSongsLoaded = true
        }
    }

    private fun isRequestCurrent(generation: Long, baseUrl: String): Boolean {
        return generation == requestGeneration && getState().baseUrl.trim() == baseUrl
    }

    private fun currentFeedJob(feed: SongsFeed): Job? {
        return when (feed) {
            SongsFeed.Top -> topSongsRefreshJob
            SongsFeed.Recent -> recentSongsRefreshJob
            SongsFeed.Trending -> trendingSongsRefreshJob
        }
    }

    private fun setFeedJob(feed: SongsFeed, job: Job?) {
        when (feed) {
            SongsFeed.Top -> topSongsRefreshJob = job
            SongsFeed.Recent -> recentSongsRefreshJob = job
            SongsFeed.Trending -> trendingSongsRefreshJob = job
        }
    }

    private fun cancelAllJobs() {
        refreshSongsJob?.cancel()
        refreshSongsJob = null
        topSongsRefreshJob?.cancel()
        topSongsRefreshJob = null
        recentSongsRefreshJob?.cancel()
        recentSongsRefreshJob = null
        trendingSongsRefreshJob?.cancel()
        trendingSongsRefreshJob = null
        spotifySearchJob?.cancel()
        spotifySearchJob = null
        videoMatchesJob?.cancel()
        videoMatchesJob = null
    }
}
