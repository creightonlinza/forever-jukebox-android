package com.foreverjukebox.app.ui

import androidx.annotation.StringRes
import com.foreverjukebox.app.R
import com.foreverjukebox.app.ui.loading.LoadingStep
import com.foreverjukebox.app.autocanonizer.AutocanonizerData
import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.DEFAULT_MAX_FAVORITES
import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.DefaultThemeMode
import com.foreverjukebox.app.data.ThemeMode
import com.foreverjukebox.app.data.canonicalTrackId
import com.foreverjukebox.app.data.parseTrackId
import com.foreverjukebox.app.engine.AnchorParam
import com.foreverjukebox.app.engine.UpcomingJump
import com.foreverjukebox.app.engine.VisualizationData
import com.foreverjukebox.app.net.CleartextPolicy
import com.foreverjukebox.app.net.FeedbackClient
import com.foreverjukebox.app.net.FeedbackForm
import com.foreverjukebox.app.visualization.JumpLine
import com.foreverjukebox.app.visualization.defaultVisualizationIndex
import com.foreverjukebox.app.wubmachine.WubRenderedPart
import java.net.URI
import kotlinx.serialization.Serializable

enum class TabId {
    Input,
    Top,
    Search,
    Play,
    Faq
}

enum class TopSongsTab {
    TopSongs,
    Trending,
    Recent,
    Favorites
}

/**
 * Sub-tabs of the Search panel. The Upload tab hosts the user-source paths (add by link, upload a
 * file) and is offered only when the server allows at least one of them; otherwise the panel shows
 * the Search content alone with no sub-tab row.
 */
enum class SearchPanelTab {
    Search,
    Upload
}

enum class PlaybackMode(@param:StringRes val label: Int) {
    Jukebox(R.string.playback_jukebox),
    Autocanonizer(R.string.playback_autocanonizer),
    WubMachine(R.string.playback_wub_machine)
}

// Jukebox is the implicit default and maps to null so untagged/legacy tracks fall
// back to jukebox on the way back in; the other modes are persisted explicitly.
fun PlaybackMode.toFavoritePlayModeOrNull(): FavoritePlayMode? = when (this) {
    PlaybackMode.Autocanonizer -> FavoritePlayMode.Autocanonizer
    PlaybackMode.WubMachine -> FavoritePlayMode.WubMachine
    PlaybackMode.Jukebox -> null
}

// Legacy favorites predate autocanonizer favorites and decode to a null playMode; they and
// modes this build does not know play as jukebox.
fun FavoritePlayMode?.toPlaybackMode(): PlaybackMode = when (this) {
    FavoritePlayMode.Autocanonizer -> PlaybackMode.Autocanonizer
    FavoritePlayMode.WubMachine -> PlaybackMode.WubMachine
    else -> PlaybackMode.Jukebox
}

enum class JukeboxAudioMode(
    val wireValue: String,
    @param:StringRes val label: Int,
    val playbackRate: Double,
    val nativeModeCode: Int,
    val supportsIntensity: Boolean = false
) {
    Off("off", R.string.common_off, 1.0, 0),
    Nightcore("nightcore", R.string.audio_modes_nightcore, 1.2, 1, supportsIntensity = true),
    Daycore("daycore", R.string.audio_modes_daycore, 0.8, 2, supportsIntensity = true),
    Vaporwave("vaporwave", R.string.audio_modes_vaporwave, 0.65, 3, supportsIntensity = true),
    EightD("eight_d", R.string.audio_modes_eight_d, 1.0, 4),
    Lofi("lofi", R.string.audio_modes_lofi, 1.0, 5),
    EightBit("eight_bit", R.string.audio_modes_eight_bit, 1.0, 6),
    Underwater("underwater", R.string.audio_modes_underwater, 1.0, 7),
    Cathedral("cathedral", R.string.audio_modes_cathedral, 1.0, 8),
    Cowbell("cowbell", R.string.audio_modes_cowbell, 1.0, 9),
    Swing("swing", R.string.audio_modes_swing, 1.0, 10);

    companion object {
        fun fromWireValue(value: String?): JukeboxAudioMode? {
            val normalized = value?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

object AudioModeIntensity {
    const val MIN = 50
    const val MAX = 150
    const val DEFAULT = 100

    fun clamp(value: Int): Int = value.coerceIn(MIN, MAX)

    // Absence/blank/invalid resolves to DEFAULT; a mode that doesn't support
    // intensity ignores the raw value entirely so stale values never carry over.
    fun parse(raw: String?, mode: JukeboxAudioMode?): Int {
        if (raw == null || mode == null || !mode.supportsIntensity) return DEFAULT
        return clamp(raw.trim().toIntOrNull() ?: return DEFAULT)
    }

    // Emitted only when meaningful and non-default, so DEFAULT is always
    // represented by absence in persisted/shared strings.
    fun wireParamOrNull(mode: JukeboxAudioMode?, intensity: Int): String? {
        if (mode == null || !mode.supportsIntensity) return null
        val clamped = clamp(intensity)
        if (clamped == DEFAULT) return null
        return "ai=$clamped"
    }

    fun scaleRate(rate: Double, intensity: Int): Double {
        if (intensity == DEFAULT) return rate
        return 1.0 + (rate - 1.0) * (clamp(intensity) / 100.0)
    }
}

data class AudioModeOption(
    val wireValue: String,
    val label: UiText
)

val localAudioModeOptions: List<AudioModeOption> = JukeboxAudioMode.entries.map {
    AudioModeOption(wireValue = it.wireValue, label = UiText.Res(it.label))
}

enum class SleepTimerOption(val label: UiText, val durationMs: Long?) {
    Off(UiText.Res(R.string.sleep_timer_off), null),
    Minutes15(UiText.Res(R.string.sleep_timer_minutes, 15), 15L * 60L * 1000L),
    Minutes30(UiText.Res(R.string.sleep_timer_minutes, 30), 30L * 60L * 1000L),
    Minutes45(UiText.Res(R.string.sleep_timer_minutes, 45), 45L * 60L * 1000L),
    Hour1(UiText.Res(R.string.sleep_timer_one_hour), 60L * 60L * 1000L),
    Hours2(UiText.Res(R.string.sleep_timer_two_hours), 2L * 60L * 60L * 1000L)
}

data class SleepTimerUiState(
    val selectedOption: SleepTimerOption = SleepTimerOption.Off,
    val remainingMs: Long = 0L,
    val isActive: Boolean = false
)

data class ExportUiState(
    val isExporting: Boolean = false,
    val progressPercent: Int = 0,
    val completedFileName: String? = null,
    val errorMessage: UiText? = null
)

data class UiState(
    val appMode: AppMode? = null,
    val baseUrl: String = "",
    val adminKey: String = "",
    val castEnabled: Boolean = false,
    val showAppModeGate: Boolean = true,
    val showBaseUrlPrompt: Boolean = false,
    val localSelectedFileName: String? = null,
    val localAnalysisJsonPath: String? = null,
    val localCachedTracks: List<LocalCachedTrack> = emptyList(),
    val localCachedTrackErrorMessage: UiText? = null,
    val localAnalysisSortKey: FavoriteSortKey = FavoriteSortKey.Title,
    val localAnalysisSortDirection: FavoriteSortDirection = FavoriteSortDirection.Ascending,
    val themeMode: ThemeMode = DefaultThemeMode,
    val activeTab: TabId = TabId.Top,
    val twoPane: Boolean = false,
    val topSongsTab: TopSongsTab = TopSongsTab.TopSongs,
    val searchPanelTab: SearchPanelTab = SearchPanelTab.Search,
    val cacheSizeBytes: Long = 0,
    val favorites: List<FavoriteTrack> = emptyList(),
    val favoritesSortKey: FavoriteSortKey = FavoriteSortKey.Title,
    val favoritesSortDirection: FavoriteSortDirection = FavoriteSortDirection.Ascending,
    val favoritesSyncCode: String? = null,
    val favoritesCombining: Boolean = false,
    val allowFavoritesSync: Boolean = false,
    val allowTrackReports: Boolean = false,
    val maxFavorites: Int = DEFAULT_MAX_FAVORITES,
    val maxTrackLengthMinutes: Double? = null,
    val allowUserUrl: Boolean = false,
    val allowUserUpload: Boolean = false,
    val maxUploadSizeBytes: Long? = null,
    val allowedUploadExts: List<String> = emptyList(),
    // Null hides the feedback button: no server config names a form.
    val feedbackForm: FeedbackForm? = null,
    val loadingAudioFeedbackEnabled: Boolean = false,
    val castDebugOverlayEnabled: Boolean = false,
    val trackLengthLimitErrorMessage: UiText? = null,
    val favoritesSyncLoading: Boolean = false,
    val listenFavoriteToggleInFlight: Boolean = false,
    val versionUpdatePrompt: VersionUpdatePrompt? = null,
    val whatsNewVersionCodeLoaded: Boolean = false,
    val lastShownWhatsNewVersionCode: Int? = null,
    val whatsNewPrompt: WhatsNewPrompt? = null,
    val search: SearchState = SearchState(),
    val playback: PlaybackState = PlaybackState(),
    val playlist: JukeboxPlaylistState = JukeboxPlaylistState(),
    val tuning: TuningState = TuningState(),
    val sleepTimer: SleepTimerUiState = SleepTimerUiState(),
    val export: ExportUiState = ExportUiState(),
    val fullscreenVisualizationVisible: Boolean = false,
    val offline: Boolean = false,
    val hasNetwork: Boolean = true,
    val serverTrackCache: ServerTrackCacheSnapshot = ServerTrackCacheSnapshot()
)

data class LocalCachedTrack(
    val localId: String,
    val title: String,
    val artist: String?,
    val sourceUri: String?,
    val durationSeconds: Double?
)

data class FailedLoadRetryRequest(
    val trackId: String,
    val title: String?,
    val artist: String?,
    val tuningParams: String?,
    val playAfterLoaded: Boolean
)

data class VersionUpdatePrompt(
    val latestVersion: String,
    val downloadUrl: String
)

data class WhatsNewPrompt(
    val versionCode: Int,
    val title: UiText,
    val bullets: List<String>
)

data class SearchState(
    val query: String = "",
    val topSongs: List<RemoteSongItem> = emptyList(),
    val topSongsLoading: Boolean = false,
    val topSongsErrorMessage: UiText? = null,
    val trendingSongs: List<RemoteSongItem> = emptyList(),
    val trendingSongsLoading: Boolean = false,
    val trendingSongsErrorMessage: UiText? = null,
    val recentSongs: List<RemoteSongItem> = emptyList(),
    val recentSongsLoading: Boolean = false,
    val recentSongsErrorMessage: UiText? = null,
    val spotifyResults: List<RemoteMusicSearchItem> = emptyList(),
    val spotifyLoading: Boolean = false,
    val videoMatches: List<RemoteVideoSearchItem> = emptyList(),
    val youtubeLoading: Boolean = false,
    val pendingTrackName: String? = null,
    val pendingTrackArtist: String? = null,
    val urlErrorMessage: UiText? = null
)

data class AutocanonizerUiState(
    val mainSeconds: Double = 0.0,
    val otherSeconds: Double = 0.0,
    val trackDurationSeconds: Double = 0.0
)

/** The rendered Wub Machine remix and the playhead over it. */
data class WubMachineUiState(
    val parts: List<WubRenderedPart> = emptyList(),
    // Waveform peaks of the remix, one per bin across its length.
    val peaks: List<Float> = emptyList(),
    val durationSeconds: Double = 0.0,
    val positionSeconds: Double = 0.0,
    // Repeat the body of the remix (between its intro and ending) instead of ending.
    val loop: Boolean = false
)

/**
 * Sender-owned phase of pushing a track to the cast receiver. Written only by the sender-side cast
 * code; [reduceCastStatus] never sets it and only clears it once the receiver reports status for
 * [trackId] (or a terminal error), so periodic statuses from the still-playing previous track can't
 * stomp an in-flight transfer.
 */
sealed interface CastTransfer {
    val trackId: String

    /** Audio/analysis PUTs to the relay. [percent] is null when the audio size is unknown. */
    data class Uploading(override val trackId: String, val percent: Int?) : CastTransfer

    /** LOAD sent (or pull registered); waiting for the receiver's first status for this track. */
    data class WaitingForReceiver(override val trackId: String) : CastTransfer
}

data class PlaybackState(
    val playMode: PlaybackMode = PlaybackMode.Jukebox,
    val jukeboxAudioMode: JukeboxAudioMode = JukeboxAudioMode.Off,
    val jukeboxAudioModeIntensity: Int = AudioModeIntensity.DEFAULT,
    val canonizerFinishOutSong: Boolean = false,
    val analysisProgress: Int? = null,
    val analysisMessage: UiText? = null,
    val analysisErrorMessage: UiText? = null,
    // Set with each surfaced error: the failure is one an immediate retry cannot fix.
    val analysisErrorRetryBlocked: Boolean = false,
    val analysisInFlight: Boolean = false,
    val analysisCalculating: Boolean = false,
    val audioLoading: Boolean = false,
    // The active step of the track load in progress; null before the load has a job id or after it ends.
    val loadingStep: LoadingStep? = null,
    // True while the loading screen plays out its steps; playback stays hidden until then.
    val loadingShown: Boolean = false,
    // Bumped for every new track, so the loading screen can tell one track's load from the next.
    val loadSerial: Int = 0,
    // True once a load has a title; a cast load sets it even untitled, so the cast notification shows "Unknown".
    val hasDisplayTitle: Boolean = false,
    val audioLoaded: Boolean = false,
    val analysisLoaded: Boolean = false,
    // True once the player holds a swung copy of the loaded track.
    val swingReady: Boolean = false,
    // Percent complete of the swing render in flight; null when none is running.
    val swingProgress: Int? = null,
    // True once the Wub Machine player holds the loaded track's remix.
    val wubReady: Boolean = false,
    // Percent complete of the current stage of the remix render in flight; null when none is running.
    val wubProgress: Int? = null,
    // True while that render is decoding its samples, before any of the remix is built.
    val wubLoadingSamples: Boolean = false,
    // True once the render in flight has loaded samples, so the loading screen keeps that step.
    val wubRenderLoadedSamples: Boolean = false,
    // Set when the last remix render failed; the next play request clears it and retries.
    val wubRenderFailed: Boolean = false,
    val wubMachine: WubMachineUiState = WubMachineUiState(),
    val playAfterLoaded: Boolean = false,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val beatsPlayed: Int = 0,
    val listenTime: String = "00:00:00",
    val trackDurationSeconds: Double? = null,
    val castTotalBeats: Int? = null,
    val castTotalBranches: Int? = null,
    val trackTitle: String? = null,
    val trackArtist: String? = null,
    val vizData: VisualizationData? = null,
    val selectedEdgeId: Int? = null,
    val autocanonizerData: AutocanonizerData? = null,
    val autocanonizer: AutocanonizerUiState = AutocanonizerUiState(),
    val activeVizIndex: Int = defaultVisualizationIndex,
    val spectrumEnabled: Boolean = false,
    val currentBeatIndex: Int = -1,
    val beatVisits: List<Int> = emptyList(),
    val canonizerOtherIndex: Int? = null,
    val canonizerTileColorOverrides: Map<Int, String> = emptyMap(),
    val lastJumpFromIndex: Int? = null,
    val jumpLine: JumpLine? = null,
    val upcomingJump: UpcomingJump? = null,
    val lastJobId: String? = null,
    val lastYouTubeId: String? = null,
    // Content URI of the currently loaded local track. Non-null marks the track as a Local-mode cast
    // candidate; the relay reports the bare fingerprint (== cacheKey) in the status jobId field, so
    // lastJobId cannot be relied on to identify a local cast. Set on local load, cleared otherwise.
    val localSourceUri: String? = null,
    val lastTrackCreatedAtEpochMs: Long? = null,
    val castPlaybackState: String? = null,
    val isCastLoading: Boolean = false,
    val castTransfer: CastTransfer? = null,
    val castAudioModeWireValue: String = JukeboxAudioMode.Off.wireValue,
    val castAudioModeIntensity: Int = AudioModeIntensity.DEFAULT,
    val castSupportedAudioModes: List<AudioModeOption> = emptyList(),
    val deleteEligible: Boolean = false,
    val deleteInFlight: Boolean = false,
    val isCasting: Boolean = false,
    val castDeviceName: String? = null
)

internal fun AutocanonizerUiState.withCursorTimes(
    mainSeconds: Double,
    otherSeconds: Double
): AutocanonizerUiState {
    return copy(
        mainSeconds = mainSeconds,
        otherSeconds = otherSeconds
    )
}

internal fun AutocanonizerUiState.withResetCursorTimes(): AutocanonizerUiState {
    return copy(
        mainSeconds = 0.0,
        otherSeconds = 0.0
    )
}

internal fun autocanonizerUiStateForTrack(trackDurationSeconds: Double): AutocanonizerUiState {
    return AutocanonizerUiState(trackDurationSeconds = trackDurationSeconds)
}

internal fun playbackStateAfterAutocanonizerPause(playback: PlaybackState): PlaybackState {
    return playback.copy(
        isRunning = false,
        isPaused = true,
        canonizerOtherIndex = null
    )
}

internal fun playbackStateAfterAutocanonizerStop(playback: PlaybackState): PlaybackState {
    return playback.copy(
        isRunning = false,
        isPaused = false,
        canonizerOtherIndex = null,
        autocanonizer = playback.autocanonizer.withResetCursorTimes()
    )
}

internal fun playbackStateAfterAutocanonizerStart(playback: PlaybackState): PlaybackState {
    return playback.copy(
        beatsPlayed = 0,
        currentBeatIndex = -1,
        beatVisits = emptyList(),
        canonizerOtherIndex = null,
        canonizerTileColorOverrides = emptyMap(),
        lastJumpFromIndex = null,
        jumpLine = null,
        autocanonizer = playback.autocanonizer.withResetCursorTimes()
    )
}

data class TuningState(
    // The threshold the user chose, or null to let the track decide. Auto is the ground state: only
    // loading saved params, moving the threshold control, or resetting ever writes this.
    val threshold: Int? = null,
    // What auto resolves to on this track. Display only — never compared, never persisted.
    val computedThreshold: Int? = null,
    val minProb: Int = 18,
    val maxProb: Int = 50,
    val ramp: Int = 10,
    val highlightAnchorBranch: Boolean = false,
    val highlightUpcomingJump: Boolean = true,
    val justBackwards: Boolean = false,
    val minJumpDistancePercent: Int = 0,
    val removeSequential: Boolean = false,
    // Receiver-reported while casting; on device they mirror the engine.
    // The anchor is the `ab` value: a branch id or a custom beat pair.
    val deletedEdgeIds: List<Int> = emptyList(),
    val anchor: AnchorParam? = null
)

@Serializable
data class TrackMetaJson(
    val title: String? = null,
    val artist: String? = null,
    val duration: Double? = null
)

data class LoadingTrackMetadata(
    val title: String,
    val artist: String?
)

val serverModeTabs: List<TabId> = listOf(TabId.Top, TabId.Search, TabId.Play, TabId.Faq)
val localModeTabs: List<TabId> = listOf(TabId.Input, TabId.Play, TabId.Faq)
val defaultOnboardingMode: AppMode = AppMode.Local

fun tabsForMode(mode: AppMode?): List<TabId> {
    if (!BuildConfig.SERVER_MODE_AVAILABLE) {
        return localModeTabs
    }
    return when (mode) {
        AppMode.Local -> localModeTabs
        AppMode.Server, null -> serverModeTabs
    }
}

fun defaultTabForMode(mode: AppMode?): TabId {
    if (!BuildConfig.SERVER_MODE_AVAILABLE) {
        return TabId.Input
    }
    return when (mode) {
        AppMode.Local -> TabId.Input
        AppMode.Server, null -> TabId.Top
    }
}

fun coerceTabForMode(mode: AppMode?, tabId: TabId): TabId {
    return if (tabsForMode(mode).contains(tabId)) {
        tabId
    } else {
        defaultTabForMode(mode)
    }
}

/** The Upload sub-tab exists only while the server allows a user source. */
fun uploadTabAvailable(allowUserUrl: Boolean, allowUserUpload: Boolean): Boolean =
    allowUserUrl || allowUserUpload

/**
 * Drop an Upload selection back to Search when no user source is allowed, so the selected tab is
 * never one that nothing renders. Applied wherever the selection is written rather than only where
 * the config lands, so a selection made in the frame a config revocation arrives cannot outlive it.
 */
fun coerceSearchPanelTab(
    tab: SearchPanelTab,
    allowUserUrl: Boolean,
    allowUserUpload: Boolean
): SearchPanelTab {
    return if (tab == SearchPanelTab.Upload && !uploadTabAvailable(allowUserUrl, allowUserUpload)) {
        SearchPanelTab.Search
    } else {
        tab
    }
}

fun shouldShowAppModeGate(mode: AppMode?): Boolean {
    return BuildConfig.SERVER_MODE_AVAILABLE && mode == null
}

fun shouldShowBaseUrlPrompt(mode: AppMode?, baseUrl: String): Boolean {
    if (!BuildConfig.SERVER_MODE_AVAILABLE) return false
    return mode == AppMode.Server && !isValidBaseUrl(baseUrl)
}

/**
 * The host a feedback report carries: the [baseUrl] origin in Server mode, null otherwise
 * (Local mode talks to no server, and Play builds are always in Local mode).
 */
fun feedbackHost(mode: AppMode?, baseUrl: String): String? =
    if (mode == AppMode.Server) FeedbackClient.hostSummary(baseUrl) else null

fun shouldShowServerListenActions(mode: AppMode?): Boolean {
    return BuildConfig.SERVER_MODE_AVAILABLE && mode == AppMode.Server
}

fun shouldShowDeleteTrackAction(
    mode: AppMode?,
    playback: PlaybackState,
    adminKey: String
): Boolean {
    return BuildConfig.SERVER_MODE_AVAILABLE &&
        mode == AppMode.Server &&
        !playback.lastJobId.isNullOrBlank() &&
        (playback.deleteEligible || adminKey.isNotBlank())
}

fun shouldShowReportTrackAction(
    mode: AppMode?,
    playback: PlaybackState,
    adminKey: String,
    allowTrackReports: Boolean
): Boolean {
    return BuildConfig.SERVER_MODE_AVAILABLE &&
        allowTrackReports &&
        mode == AppMode.Server &&
        !playback.lastJobId.isNullOrBlank() &&
        !shouldShowDeleteTrackAction(mode, playback, adminKey)
}

fun shouldShowLocalLoadingCancel(mode: AppMode?, playback: PlaybackState): Boolean {
    return mode == AppMode.Local &&
        playback.analysisInFlight &&
        !playback.audioLoading &&
        playback.analysisMessage != AUDIO_LOADING_MESSAGE
}

fun shouldShowPlayAfterLoadedOption(mode: AppMode?, playback: PlaybackState): Boolean {
    return (mode == AppMode.Local || mode == AppMode.Server) &&
        !playback.isCasting &&
        playback.isLoading()
}

fun shouldStartPlayAfterLoaded(playback: PlaybackState): Boolean {
    return playback.playAfterLoaded &&
        !playback.isCasting &&
        playback.audioLoaded &&
        playback.analysisLoaded &&
        !playback.isLoading() &&
        playback.analysisErrorMessage == null &&
        !playback.isPreparingRenderedAudio() &&
        !playback.isRunning
}

fun shouldEnablePlayAfterLoadedForPlaylistSkip(state: UiState): Boolean {
    return !state.playback.isCasting &&
        shouldShowActivePlaylistControls(state.playlist)
}

fun PlaybackState.isLoading(): Boolean = analysisInFlight || analysisCalculating || audioLoading

/**
 * Swing plays a pre-rendered copy of the track. From the moment a loaded
 * jukebox track has the mode selected until that copy exists, playback waits.
 * Selecting the mode before the track has loaded defers the wait until it has.
 */
fun PlaybackState.isPreparingSwing(): Boolean {
    return !isCasting &&
        playMode == PlaybackMode.Jukebox &&
        jukeboxAudioMode == JukeboxAudioMode.Swing &&
        audioLoaded &&
        analysisLoaded &&
        !swingReady
}

/**
 * The Wub Machine plays a rendered remix of the track. From the moment a loaded track has
 * the mode selected until that remix exists, playback waits. A failed render stops the wait
 * until the next play request retries it.
 */
fun PlaybackState.isPreparingWubMachine(): Boolean {
    return !isCasting &&
        playMode == PlaybackMode.WubMachine &&
        audioLoaded &&
        analysisLoaded &&
        !wubReady &&
        !wubRenderFailed
}

/** Playback is waiting on a rendered copy of the track in whichever mode needs one. */
fun PlaybackState.isPreparingRenderedAudio(): Boolean = isPreparingSwing() || isPreparingWubMachine()

fun PlaybackState.isTrackLoading(): Boolean {
    return isLoading() || isCastLoading || castTransfer != null || castPlaybackState == "loading"
}

fun shouldPlayLoadingAudioFeedback(state: UiState): Boolean {
    return state.loadingAudioFeedbackEnabled &&
        !state.playback.isCasting &&
        state.playback.isLoading()
}

fun resolveLoadingTrackMetadata(
    playback: PlaybackState,
    localSelectedFileName: String?
): LoadingTrackMetadata? {
    val title = playback.trackTitle.takeIfNotBlank()
        ?: localSelectedFileName.takeIfNotBlank()
        ?: return null
    return LoadingTrackMetadata(
        title = title,
        artist = playback.trackArtist.takeIfNotBlank()
    )
}

/**
 * The single track id this playback state resolves to: the job id when known, else
 * the YouTube source id for tracks that have no job yet. Shared by retry and
 * analytics so both always name the same track.
 */
fun PlaybackState.resolvedTrackIdOrNull(): String? {
    shareTrackIdOrNull()?.let { return it }
    return lastYouTubeId.takeIfNotBlank()
}

/**
 * Track id a failed load can be retried with. Only ids the load pipeline can parse
 * qualify: advertising a retry for an unloadable id would leave the failed
 * notification's button a silent dead end, with no load ever starting to resync it.
 */
fun PlaybackState.retryTrackIdOrNull(): String? {
    return resolvedTrackIdOrNull()?.takeIf { parseTrackId(it) != null }
}

/**
 * Whether the transport button doubles as a retry surface: an error is showing and
 * there is a track id to reload. This also decides failed-notification visibility —
 * while true, the playback notification stays up so the button remains reachable.
 * What a press actually does (resume from memory vs. reload) is decided at press
 * time via [failedTrackStillPlayable].
 */
fun shouldRetryFailedLoadFromTransport(state: UiState): Boolean {
    return BuildConfig.SERVER_MODE_AVAILABLE &&
        state.appMode == AppMode.Server &&
        state.playback.analysisErrorMessage != null &&
        !state.playback.isTrackLoading() &&
        !state.playback.retryTrackIdOrNull().isNullOrBlank()
}

/**
 * Whether the in-app failed-load status shows its retry icon. It is withheld for
 * failures an immediate retry cannot fix, such as a YouTube bot-check block. Governs
 * only that icon: failed-notification visibility and transport press behavior are
 * [shouldRetryFailedLoadFromTransport]'s and [transportRetryPressAction]'s calls.
 */
fun shouldOfferInAppLoadRetry(state: UiState): Boolean {
    return state.appMode == AppMode.Server &&
        !state.playback.analysisErrorRetryBlocked
}

/**
 * A track with a surfaced error whose audio and analysis are still fully loaded —
 * a transport press should resume playback from memory rather than reload from
 * the server. Press behavior only; visibility of the failed notification is
 * [shouldRetryFailedLoadFromTransport]'s call.
 */
fun failedTrackStillPlayable(playback: PlaybackState): Boolean {
    return hasSettledLoadError(playback) && playback.audioLoaded && playback.analysisLoaded
}

/** The current track failed to load and is neither playable nor loading. */
fun currentLoadFailed(playback: PlaybackState): Boolean {
    return hasSettledLoadError(playback) && !(playback.audioLoaded && playback.analysisLoaded)
}

private fun hasSettledLoadError(playback: PlaybackState): Boolean {
    return playback.analysisErrorMessage != null && !playback.isCasting && !playback.isTrackLoading()
}

/** What a transport press does while a failed notification is showing. */
enum class TransportRetryPressAction {
    /** The failed track is still fully loaded; resume it from memory. */
    ResumePlayback,

    /** Reload the track from the server via the retry flow. */
    RetryLoad
}

fun transportRetryPressAction(playback: PlaybackState): TransportRetryPressAction {
    return if (failedTrackStillPlayable(playback)) {
        TransportRetryPressAction.ResumePlayback
    } else {
        TransportRetryPressAction.RetryLoad
    }
}

// An on-device load holds its tuning as pending until the analysis is loaded; a cast load has it live at once.
fun failedLoadRetryRequest(
    playback: PlaybackState,
    pendingTuningParams: String?,
    liveTuningParams: () -> String?
): FailedLoadRetryRequest? {
    val trackId = playback.retryTrackIdOrNull() ?: return null
    return FailedLoadRetryRequest(
        trackId = trackId,
        title = playback.trackTitle,
        artist = playback.trackArtist,
        tuningParams = if (playback.analysisLoaded || playback.isCasting) liveTuningParams() else pendingTuningParams,
        playAfterLoaded = playback.playAfterLoaded
    )
}

internal fun shouldBlockPlaybackChangeWhileLoading(playback: PlaybackState): Boolean {
    return playback.isTrackLoading()
}

const val EXPORT_MIN_SDK = 29
const val EXPORT_MIN_DURATION_SECONDS = 5
const val EXPORT_MAX_DURATION_SECONDS = 2 * 60 * 60

/**
 * Whether the audio-export action is available: Local mode on a device with the
 * scoped-storage pending-entry flow (API 29+), and a fully loaded, non-casting
 * track. Wub Machine mode also needs its rendered remix.
 */
fun shouldShowExportAction(
    mode: AppMode?,
    playback: PlaybackState,
    sdkInt: Int
): Boolean {
    val exportableMode = when (playback.playMode) {
        PlaybackMode.Jukebox, PlaybackMode.Autocanonizer -> true
        PlaybackMode.WubMachine -> playback.wubReady
    }
    return mode == AppMode.Local &&
        sdkInt >= EXPORT_MIN_SDK &&
        !playback.isCasting &&
        exportableMode &&
        playback.audioLoaded &&
        playback.analysisLoaded &&
        !playback.isTrackLoading()
}

/**
 * Whether the export button and dialog are reachable. A running export keeps
 * its controls (progress, cancel) even when the start conditions no longer
 * hold — casting, a mode switch, or a new load must not strand an in-flight
 * export with no way to see or stop it.
 */
fun shouldShowExportControls(
    mode: AppMode?,
    playback: PlaybackState,
    isExporting: Boolean,
    sdkInt: Int
): Boolean {
    return isExporting || shouldShowExportAction(mode, playback, sdkInt)
}

fun clampExportDurationSeconds(value: Int): Int {
    return value.coerceIn(EXPORT_MIN_DURATION_SECONDS, EXPORT_MAX_DURATION_SECONDS)
}

/** Export duration defaults to the loaded track's own length, like the web app. */
fun defaultExportDurationSeconds(trackDurationSeconds: Double?): Int {
    val rounded = trackDurationSeconds?.let { Math.round(it).toInt() }
        ?: EXPORT_DEFAULT_DURATION_SECONDS
    return clampExportDurationSeconds(rounded)
}

private const val EXPORT_DEFAULT_DURATION_SECONDS = 60

fun shouldShowFullscreenVisualization(playback: PlaybackState): Boolean {
    return !playback.isCasting &&
        playback.audioLoaded &&
        playback.analysisLoaded &&
        playback.analysisErrorMessage == null
}

fun stateAfterFullscreenVisualizationOpen(current: UiState): UiState {
    return if (shouldShowFullscreenVisualization(current.playback)) {
        current.copy(fullscreenVisualizationVisible = true)
    } else {
        current
    }
}

fun stateAfterFullscreenVisualizationClose(current: UiState): UiState {
    return current.copy(fullscreenVisualizationVisible = false)
}

fun stateAfterFullscreenVisualizationSync(current: UiState): UiState {
    return if (
        current.fullscreenVisualizationVisible &&
        !shouldShowFullscreenVisualization(current.playback)
    ) {
        stateAfterFullscreenVisualizationClose(current)
    } else {
        current
    }
}

fun PlaybackState.hasCastTrack(): Boolean {
    return !lastJobId.isNullOrBlank()
}

fun PlaybackState.shareTrackIdOrNull(): String? {
    val jobId = lastJobId?.trim().orEmpty()
    if (jobId.isNotBlank()) {
        return jobId
    }
    return null
}

fun PlaybackState.reusableTrackIdsForMatching(): Set<String> {
    val ids = linkedSetOf<String>()
    canonicalTrackId(lastJobId)?.let(ids::add)
    canonicalTrackId(lastYouTubeId)?.let(ids::add)
    return ids
}

fun PlaybackState.castControlsReady(): Boolean {
    return isCasting &&
        hasCastTrack() &&
        castTransfer == null &&
        castPlaybackState != "loading" &&
        analysisErrorMessage == null
}

fun shouldShowPlaybackTransport(playback: PlaybackState): Boolean {
    return !playback.isCasting || playback.castControlsReady()
}

/** What the cast screen's status area should show; null renders the idle cast content. */
sealed interface CastScreenStatus {
    data class Failed(val message: UiText, val canRetry: Boolean) : CastScreenStatus
    data class Analyzing(val progress: Int?, val message: UiText, val showCancel: Boolean) : CastScreenStatus
    data class Uploading(val percent: Int?) : CastScreenStatus
    data object WaitingForReceiver : CastScreenStatus
}

fun resolveCastScreenStatus(mode: AppMode?, playback: PlaybackState): CastScreenStatus? {
    if (!playback.isCasting) return null
    val error = playback.analysisErrorMessage
    if (error != null) {
        // Retry only makes sense for errors from the cast pipeline (upload/pull/receiver), which
        // set castPlaybackState = "error"; local analysis failures have nothing to re-send.
        return CastScreenStatus.Failed(error, canRetry = playback.castPlaybackState == "error")
    }
    if (playback.analysisInFlight || playback.analysisCalculating) {
        return CastScreenStatus.Analyzing(
            progress = playback.analysisProgress,
            message = if (playback.analysisCalculating) {
                UiText.Res(R.string.loading_calculating_pathways)
            } else {
                playback.analysisMessage ?: UiText.Res(R.string.loading_processing_audio)
            },
            showCancel = shouldShowLocalLoadingCancel(mode, playback)
        )
    }
    return when (val transfer = playback.castTransfer) {
        is CastTransfer.Uploading -> CastScreenStatus.Uploading(transfer.percent)
        is CastTransfer.WaitingForReceiver -> CastScreenStatus.WaitingForReceiver
        // Server-mode / receiver-side loading arrives via receiver status alone.
        null -> if (playback.hasCastTrack() && (playback.isCastLoading || playback.castPlaybackState == "loading")) {
            CastScreenStatus.WaitingForReceiver
        } else {
            null
        }
    }
}

fun PlaybackState.castReceiverDetailsReady(): Boolean {
    return !isCasting || castControlsReady()
}

fun PlaybackState.shouldShowCastNotification(): Boolean {
    if (!isCasting) return false
    if (isRunning) return true
    if (!trackTitle.isNullOrBlank() || !trackArtist.isNullOrBlank()) return true
    if (!shareTrackIdOrNull().isNullOrBlank()) return true
    return hasDisplayTitle
}

// A cast load with no track title shows "Unknown" until the receiver reports one.
fun PlaybackState.castNotificationTitle(): UiText? = when {
    !trackTitle.isNullOrBlank() -> UiText.Raw(trackTitle)
    hasDisplayTitle -> UiText.Res(R.string.common_unknown)
    else -> null
}

fun shouldCancelLocalAnalysisOnTabChange(
    mode: AppMode?,
    isLocalAnalysisRunning: Boolean,
    targetTab: TabId
): Boolean {
    if (mode != AppMode.Local || !isLocalAnalysisRunning) {
        return false
    }
    return when (targetTab) {
        TabId.Input, TabId.Play, TabId.Faq -> false
        TabId.Top, TabId.Search -> false
    }
}

fun shouldCancelLocalAnalysisOnInputChange(
    mode: AppMode?,
    isLocalAnalysisRunning: Boolean
): Boolean {
    return mode == AppMode.Local && isLocalAnalysisRunning
}

fun stateAfterModeChangeReset(
    current: UiState,
    targetMode: AppMode,
    castEnabled: Boolean
): UiState {
    val resolvedTargetMode = if (BuildConfig.SERVER_MODE_AVAILABLE) targetMode else AppMode.Local
    return current.copy(
        appMode = resolvedTargetMode,
        showAppModeGate = false,
        showBaseUrlPrompt = shouldShowBaseUrlPrompt(resolvedTargetMode, current.baseUrl),
        castEnabled = castEnabled,
        localSelectedFileName = null,
        localAnalysisJsonPath = null,
        activeTab = defaultTabForMode(resolvedTargetMode),
        topSongsTab = TopSongsTab.TopSongs,
        searchPanelTab = SearchPanelTab.Search,
        search = SearchState(),
        playback = PlaybackState(
            activeVizIndex = current.playback.activeVizIndex,
            spectrumEnabled = current.playback.spectrumEnabled
        ),
        playlist = JukeboxPlaylistState(),
        tuning = TuningState(
            highlightAnchorBranch = current.tuning.highlightAnchorBranch,
            highlightUpcomingJump = current.tuning.highlightUpcomingJump
        )
    )
}

fun stateAfterLocalAnalysisCancel(current: UiState): UiState {
    return current.copy(
        activeTab = tabAfterListenReset(current, TabId.Input),
        localSelectedFileName = null,
        localAnalysisJsonPath = null
    )
}

/**
 * Cancel a local analysis started while casting: clear only the analysis fields and the provisional
 * new-track metadata so the next receiver status backfills the still-playing track. The cast session
 * itself is untouched.
 */
fun stateAfterCastAnalysisCancel(current: UiState): UiState {
    return current.copy(
        localSelectedFileName = null,
        localAnalysisJsonPath = null,
        playback = current.playback.copy(
            analysisProgress = null,
            analysisMessage = null,
            analysisErrorMessage = null,
            analysisInFlight = false,
            analysisCalculating = false,
            trackTitle = null,
            trackArtist = null,
            hasDisplayTitle = false
        )
    )
}

/**
 * A duration-cap rejection (relay or receiver) surfaces only in the track-length dialog. The
 * receiver discarded the track, so the cast screen resets to its idle no-track content instead of
 * showing the same message a second time as a Failed status.
 */
fun stateAfterCastTrackRejection(current: UiState, message: UiText): UiState {
    val cleared = stateAfterCastAnalysisCancel(current)
    return cleared.copy(
        playback = cleared.playback.copy(
            lastJobId = null,
            lastYouTubeId = null,
            trackDurationSeconds = null,
            castTotalBeats = null,
            castTotalBranches = null,
            castPlaybackState = null,
            isCastLoading = false,
            castTransfer = null
        ),
        trackLengthLimitErrorMessage = message
    )
}

private fun String?.takeIfNotBlank(): String? = this?.trim()?.takeIf { it.isNotBlank() }

fun isValidBaseUrl(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isBlank()) return false
    val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
    val scheme = parsed.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return false
    return !parsed.host.isNullOrBlank()
}

/**
 * True when [value] is a valid http:// base URL whose host is not recognizably local. Such URLs
 * are saveable — a public-looking name can still resolve to a private address (split DNS), which
 * CleartextGuardInterceptor permits — but requests to genuinely public addresses will be blocked,
 * so the server URL dialogs surface a warning at entry time.
 */
fun isCleartextUrlToUnrecognizedHost(value: String): Boolean {
    val trimmed = value.trim()
    if (!isValidBaseUrl(trimmed)) return false
    val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
    if (!parsed.scheme.equals("http", ignoreCase = true)) return false
    val host = parsed.host ?: return false
    return !CleartextPolicy.isKnownLocalHost(host)
}
