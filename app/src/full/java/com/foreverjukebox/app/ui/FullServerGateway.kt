package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AnalysisResponse
import com.foreverjukebox.app.data.AnalysisStartResponse
import com.foreverjukebox.app.data.ApiClient
import com.foreverjukebox.app.data.AppConfigResponse
import com.foreverjukebox.app.data.DeleteTokenStore
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.FavoritesSyncResponse
import com.foreverjukebox.app.data.GitHubReleaseResponse
import com.foreverjukebox.app.data.hasApkAsset
import com.foreverjukebox.app.data.ServerAppConfig
import com.foreverjukebox.app.data.SpotifySearchItem
import com.foreverjukebox.app.data.TopSongItem
import com.foreverjukebox.app.data.YoutubeSearchItem
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

fun createServerGateway(deleteTokens: DeleteTokenStore): ServerGateway =
    FullServerGateway(deleteTokens = deleteTokens)

private class FullServerGateway(
    private val api: ApiClient = ApiClient(),
    private val deleteTokens: DeleteTokenStore
) : ServerGateway {
    override val isAvailable: Boolean = true

    override val reachability = ServerReachability()

    private suspend fun <T> reportReachability(
        baseUrl: String,
        reportFailure: Boolean = true,
        block: suspend () -> T
    ): T = runCatching { block() }
        .onSuccess { reachability.onServerResult(baseUrl, true) }
        .onFailure { error ->
            serverReachedBy(error)?.takeIf { it || reportFailure }?.let { reachability.onServerResult(baseUrl, it) }
        }
        .getOrThrow()

    // A write makes one attempt, so its transport failure alone does not mark the server as down.
    private suspend fun <T> reportWrite(baseUrl: String, block: suspend () -> T): T =
        reportReachability(baseUrl, reportFailure = false, block)

    // Retry only idempotent read/download calls. Mutations must not be replayed after a
    // transient response failure unless the server provides idempotency guarantees.
    // Without a network the backoff cannot help, so a read makes one attempt.
    private suspend fun <T> retryRead(block: suspend () -> T): T = retryTransientRemoteLoad(
        maxAttempts = if (reachability.state.value.hasNetwork) REMOTE_LOAD_RETRY_MAX_ATTEMPTS else 1,
        block = block
    )

    private suspend fun <T> withReadRetry(baseUrl: String, block: suspend () -> T): T =
        reportReachability(baseUrl) { retryRead(block) }

    // The job exists once the server answered, so a cancelled load still keeps its token.
    private suspend fun saveDeleteToken(jobId: String?, token: String?) {
        if (jobId.isNullOrBlank() || token.isNullOrBlank()) return
        withContext(NonCancellable) { deleteTokens.put(jobId.trim(), token) }
    }

    override suspend fun probe(baseUrl: String) {
        runCatching { reportReachability(baseUrl) { api.getAppConfig(baseUrl) } }
            .onFailure { if (it is CancellationException) throw it }
    }

    override suspend fun searchMusic(baseUrl: String, query: String): List<RemoteMusicSearchItem> =
        withReadRetry(baseUrl) { api.searchSpotify(baseUrl, query).map { it.toRemoteMusicSearchItem() } }

    override suspend fun searchVideos(
        baseUrl: String,
        query: String,
        duration: Double
    ): List<RemoteVideoSearchItem> =
        withReadRetry(baseUrl) { api.searchYoutube(baseUrl, query, duration).map { it.toRemoteVideoSearchItem() } }

    override suspend fun fetchTopSongs(baseUrl: String, limit: Int): List<RemoteSongItem> =
        withReadRetry(baseUrl) { api.fetchTopSongs(baseUrl, limit).map { it.toRemoteSongItem() } }

    override suspend fun fetchTrendingSongs(baseUrl: String): List<RemoteSongItem> =
        withReadRetry(baseUrl) { api.fetchTrendingSongs(baseUrl).map { it.toRemoteSongItem() } }

    override suspend fun fetchRecentSongs(baseUrl: String, limit: Int): List<RemoteSongItem> =
        withReadRetry(baseUrl) { api.fetchRecentSongs(baseUrl, limit).map { it.toRemoteSongItem() } }

    override suspend fun getAppConfig(baseUrl: String): ServerAppConfig =
        withReadRetry(baseUrl) { api.getAppConfig(baseUrl).toServerAppConfig() }

    override suspend fun getAnalysis(baseUrl: String, jobId: String): TrackAnalysisResult =
        withReadRetry(baseUrl) { api.getAnalysis(baseUrl, jobId).toTrackAnalysisResult() }

    override suspend fun retryJob(baseUrl: String, jobId: String): TrackAnalysisResult =
        reportWrite(baseUrl) { api.retryJob(baseUrl, jobId).toTrackAnalysisResult() }

    override suspend fun getJobBySource(
        baseUrl: String,
        sourceProvider: String,
        sourceId: String
    ): TrackAnalysisResult? =
        withReadRetry(baseUrl) { api.getJobBySource(baseUrl, sourceProvider, sourceId)?.toTrackAnalysisResult() }

    override suspend fun getJobByTrack(
        baseUrl: String,
        title: String,
        artist: String
    ): TrackAnalysisResult? =
        withReadRetry(baseUrl) { api.getJobByTrack(baseUrl, title, artist)?.toTrackAnalysisResult() }

    override suspend fun startVideoAnalysis(
        baseUrl: String,
        videoId: String,
        title: String?,
        artist: String?
    ): TrackAnalysisStartResult =
        reportWrite(baseUrl) {
            api.startYoutubeAnalysis(baseUrl, videoId, title, artist)
                .also { saveDeleteToken(it.id, it.deleteToken) }
                .toTrackAnalysisStartResult()
        }

    override suspend fun startUrlAnalysis(
        baseUrl: String,
        url: String,
        title: String?,
        artist: String?
    ): TrackAnalysisResult =
        reportWrite(baseUrl) {
            api.startUrlAnalysis(baseUrl, url, title, artist)
                .also { saveDeleteToken(it.id, it.deleteToken) }
                .toTrackAnalysisResult()
        }

    override suspend fun uploadTrack(
        baseUrl: String,
        fileName: String,
        sizeBytes: Long,
        contentType: String?,
        onBytesWritten: ((Long) -> Unit)?,
        streamProvider: () -> InputStream
    ): TrackAnalysisResult =
        reportWrite(baseUrl) {
            api.uploadTrack(baseUrl, fileName, sizeBytes, contentType, onBytesWritten, streamProvider)
                .also { saveDeleteToken(it.id, it.deleteToken) }
                .toTrackAnalysisResult()
        }

    override suspend fun postPlay(baseUrl: String, jobId: String) {
        reportWrite(baseUrl) { api.postPlay(baseUrl, jobId) }
    }

    override suspend fun fetchAudioToFile(baseUrl: String, jobId: String, target: File): File =
        withReadRetry(baseUrl) { api.fetchAudioToFile(baseUrl, jobId, target) }

    override suspend fun deleteJob(baseUrl: String, jobId: String, adminKey: String?) {
        reportWrite(baseUrl) { api.deleteJob(baseUrl, jobId, adminKey, deleteTokens.tokenFor(jobId)) }
        deleteTokens.remove(jobId)
    }

    override suspend fun reportTrack(baseUrl: String, jobId: String, reason: TrackReportReason) {
        reportWrite(baseUrl) { api.reportTrack(baseUrl, jobId, reason.value) }
    }

    override suspend fun createFavoritesSync(
        baseUrl: String,
        favorites: List<FavoriteTrack>,
        maxFavorites: Int
    ): FavoritesSyncResult =
        reportWrite(baseUrl) {
            api.createFavoritesSync(baseUrl, favorites, maxFavorites).toFavoritesSyncResult()
        }

    override suspend fun updateFavoritesSync(
        baseUrl: String,
        code: String,
        favorites: List<FavoriteTrack>,
        maxFavorites: Int
    ): FavoritesSyncResult =
        reportWrite(baseUrl) {
            api.updateFavoritesSync(baseUrl, code, favorites, maxFavorites).toFavoritesSyncResult()
        }

    override suspend fun fetchFavoritesSync(baseUrl: String, code: String): List<FavoriteTrack> =
        withReadRetry(baseUrl) { api.fetchFavoritesSync(baseUrl, code) }

    override suspend fun fetchLatestRelease(owner: String, repo: String): ReleaseInfo? =
        retryRead { api.fetchLatestGitHubRelease(owner, repo).toReleaseInfo() }
}

private fun SpotifySearchItem.toRemoteMusicSearchItem(): RemoteMusicSearchItem {
    return RemoteMusicSearchItem(
        id = id,
        name = name,
        artist = artist,
        duration = duration,
        image = image,
        jobId = jobId
    )
}

private fun YoutubeSearchItem.toRemoteVideoSearchItem(): RemoteVideoSearchItem {
    return RemoteVideoSearchItem(
        id = id,
        title = title,
        duration = duration
    )
}

private fun TopSongItem.toRemoteSongItem(): RemoteSongItem {
    return RemoteSongItem(
        id = id,
        sourceId = sourceId,
        sourceProvider = sourceProvider,
        legacyVideoId = youtubeId,
        title = title,
        artist = artist,
        playCount = playCount
    )
}

private fun AnalysisResponse.toTrackAnalysisResult(): TrackAnalysisResult {
    return TrackAnalysisResult(
        id = id,
        status = status,
        progress = progress,
        message = message,
        sourceId = sourceId,
        sourceProvider = sourceProvider,
        legacyVideoId = youtubeId,
        createdAt = createdAt,
        result = result,
        error = error,
        errorCode = errorCode
    )
}

private fun AnalysisStartResponse.toTrackAnalysisStartResult(): TrackAnalysisStartResult {
    return TrackAnalysisStartResult(
        id = id,
        status = status,
        progress = progress,
        message = message,
        sourceId = sourceId,
        sourceProvider = sourceProvider,
        error = error,
        errorCode = errorCode
    )
}

private fun AppConfigResponse.toServerAppConfig(): ServerAppConfig {
    return ServerAppConfig(
        allowFavoritesSync = allowFavoritesSync,
        allowTrackReports = allowTrackReports,
        maxFavorites = maxFavorites,
        maxTrackLength = maxTrackLength,
        allowUserUrl = allowUserUrl,
        allowUserUpload = allowUserUpload,
        maxUploadSize = maxUploadSize,
        // Kept as the server sent it; the extension rules in UserSourcePolicy own normalization.
        allowedUploadExts = allowedUploadExts.orEmpty(),
        feedbackForm = feedbackForm
    )
}

private fun FavoritesSyncResponse.toFavoritesSyncResult(): FavoritesSyncResult {
    return FavoritesSyncResult(
        code = code,
        favorites = favorites
    )
}

private fun GitHubReleaseResponse.toReleaseInfo(): ReleaseInfo? {
    if (!hasApkAsset()) return null
    return ReleaseInfo(
        latestVersion = tagName,
        downloadUrl = htmlUrl
    )
}
