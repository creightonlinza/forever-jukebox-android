package com.foreverjukebox.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class SpotifySearchItem(
    val id: String? = null,
    val name: String? = null,
    val artist: String? = null,
    val duration: Double? = null,
    val image: String? = null,
    @SerialName("job_id") val jobId: String? = null
)

@Serializable
data class YoutubeSearchItem(
    val id: String? = null,
    val title: String? = null,
    val duration: Double? = null
)

@Serializable
data class SearchResponse<T>(
    val items: List<T> = emptyList()
)

@Serializable
data class AnalysisStartRequest(
    @SerialName("youtube_id") val youtubeId: String,
    val title: String? = null,
    val artist: String? = null
)

@Serializable
data class UrlAnalysisRequest(
    val url: String,
    val title: String? = null,
    val artist: String? = null
)

@Serializable
data class AnalysisStartResponse(
    val id: String? = null,
    val status: String? = null,
    val progress: Double? = null,
    val message: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("source_provider") val sourceProvider: String? = null,
    val error: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
    // Present only when the request created the job.
    @SerialName("delete_token") val deleteToken: String? = null
)

@Serializable
data class AnalysisResponse(
    val id: String? = null,
    val status: String? = null,
    val progress: Double? = null,
    val message: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("source_provider") val sourceProvider: String? = null,
    // Legacy decode-only field: do not use as primary client identity.
    @SerialName("youtube_id") val youtubeId: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val result: JsonElement? = null,
    val error: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
    // Present only when the request created the job.
    @SerialName("delete_token") val deleteToken: String? = null
)

@Serializable
data class AppConfigResponse(
    @SerialName("allow_user_upload") val allowUserUpload: Boolean = false,
    @SerialName("allow_user_url") val allowUserUrl: Boolean = false,
    @SerialName("allow_favorites_sync") val allowFavoritesSync: Boolean = false,
    @SerialName("allow_track_reports") val allowTrackReports: Boolean = false,
    @SerialName("max_favorites") val maxFavorites: Int = DEFAULT_MAX_FAVORITES,
    @SerialName("max_upload_size") val maxUploadSize: Long? = null,
    @SerialName("allowed_upload_exts") val allowedUploadExts: List<String>? = null,
    @SerialName("max_track_length") val maxTrackLength: Double? = null,
    @SerialName("feedback_form") val feedbackForm: String? = null
)

@Serializable
data class TopSongItem(
    val id: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("source_provider") val sourceProvider: String? = null,
    // Legacy decode-only field: do not use as primary client identity.
    @SerialName("youtube_id") val youtubeId: String? = null,
    val title: String? = null,
    val artist: String? = null,
    @SerialName("play_count") val playCount: Int? = null
)

@Serializable
data class TopSongsResponse(
    val items: List<TopSongItem> = emptyList()
)

@Serializable
data class FavoritesSyncRequest(
    @Serializable(with = LenientFavoriteTrackListSerializer::class)
    val favorites: List<FavoriteTrack> = emptyList()
)

@Serializable
data class FavoritesSyncResponse(
    val code: String? = null,
    val count: Int? = null,
    @Serializable(with = LenientFavoriteTrackListSerializer::class)
    val favorites: List<FavoriteTrack> = emptyList()
)

@Serializable
data class FavoritesSyncPayload(
    @Serializable(with = LenientFavoriteTrackListSerializer::class)
    val favorites: List<FavoriteTrack> = emptyList()
)

@Serializable
data class TrackReportRequest(
    val reason: String
)

@Serializable
data class DeleteJobResponse(
    val status: String,
    val id: String
)

@Serializable
data class GitHubReleaseAsset(
    @SerialName("name") val name: String? = null
)

@Serializable
data class GitHubReleaseResponse(
    @SerialName("tag_name") val tagName: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    @SerialName("assets") val assets: List<GitHubReleaseAsset> = emptyList()
)

fun GitHubReleaseResponse.hasApkAsset(): Boolean =
    assets.any { it.name?.trim()?.endsWith(".apk", ignoreCase = true) == true }
