package com.foreverjukebox.app.ui

import com.foreverjukebox.app.ui.loading.LoadingStep
import com.foreverjukebox.app.ui.loading.LoadingStepId
import com.foreverjukebox.app.ui.loading.LoadingTask
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.foreverjukebox.app.AppLog
import com.foreverjukebox.app.BuildConfig
import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.AppPreferences
import com.foreverjukebox.app.data.DeleteTokenStore
import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteSourceType
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.HttpStatusException
import com.foreverjukebox.app.data.isJobNotFound
import com.foreverjukebox.app.data.isNotFound
import com.foreverjukebox.app.data.SOURCE_PROVIDER_YOUTUBE
import com.foreverjukebox.app.data.SavedPlaylist
import com.foreverjukebox.app.data.ServerAppConfig
import com.foreverjukebox.app.data.ThemeMode
import com.foreverjukebox.app.data.canonicalJobId
import com.foreverjukebox.app.data.canonicalTrackId
import com.foreverjukebox.app.data.parseTrackId
import com.foreverjukebox.app.data.sanitizeMaxFavorites
import com.foreverjukebox.app.data.sourceProviderFromRaw
import com.foreverjukebox.app.engine.isCustomAnchorEdge
import com.foreverjukebox.app.audio.LoadingAudioFeedbackController
import com.foreverjukebox.app.audio.SoundPoolLoadingAudioFeedbackPlayer
import com.foreverjukebox.app.audio.SpectrumTap
import com.foreverjukebox.app.audio.SwingBeat
import com.foreverjukebox.app.wubmachine.DubstepAnalysis
import com.foreverjukebox.app.wubmachine.DubstepSampleLibrary
import com.foreverjukebox.app.wubmachine.WubMachineRemixRenderer
import com.foreverjukebox.app.wubmachine.WubRenderStage
import com.foreverjukebox.app.wubmachine.WubRemix
import com.foreverjukebox.app.local.LocalAnalysisService
import com.foreverjukebox.app.local.titleFromFileName
import com.foreverjukebox.app.net.FeedbackClient
import com.foreverjukebox.app.net.parseFeedbackForm
import com.foreverjukebox.app.playback.FocusStartResult
import com.foreverjukebox.app.playback.PlaybackBroadcasts
import com.foreverjukebox.app.playback.PlaybackControllerHolder
import com.foreverjukebox.app.playback.SleepTimer
import com.foreverjukebox.app.playback.PlaybackStartResult
import com.foreverjukebox.app.visualization.defaultVisualizationIndex
import com.foreverjukebox.app.visualization.visualizationCount
import com.foreverjukebox.app.visualization.visualizationIds
import com.foreverjukebox.app.cast.CastRelayClient
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.URI
import java.net.UnknownHostException
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.asRequestBody
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

internal suspend fun tryQueueYoutubeAnalysisForCast(
    baseUrl: String,
    youtubeId: String,
    title: String?,
    artist: String?,
    startAnalysis: suspend (baseUrl: String, youtubeId: String, title: String?, artist: String?) -> TrackAnalysisStartResult
): String? {
    val normalizedBaseUrl = baseUrl.trim()
    if (normalizedBaseUrl.isBlank()) {
        return null
    }
    return runCatching {
        canonicalJobId(startAnalysis(normalizedBaseUrl, youtubeId, title, artist).id)
    }.getOrNull()
}

/**
 * The Cast relay is configured when this flavor's receiver app ID and the relay base URL are both
 * present (BuildConfig values from Gradle properties); Cast is off otherwise.
 */
private val relayConfigured: Boolean =
    BuildConfig.RELAY_CAST_APP_ID.isNotBlank() && BuildConfig.RELAY_CAST_BASE_URL.isNotBlank()

internal fun resetSearchStateAfterTrackSelection(search: SearchState): SearchState {
    return search.copy(
        query = "",
        spotifyResults = emptyList(),
        videoMatches = emptyList(),
        youtubeLoading = false,
        pendingTrackName = null,
        pendingTrackArtist = null,
        urlErrorMessage = null
    )
}

internal data class RemoteVideoSelection(
    val youtubeId: String,
    val title: String?,
    val artist: String?
)

internal data class TrackMetadata(
    val title: String? = null,
    val artist: String? = null
)

internal fun resolveRemoteVideoSelection(
    item: RemoteVideoSearchItem,
    search: SearchState
): RemoteVideoSelection? {
    val youtubeId = item.id.takeIfNotBlank() ?: return null
    val pendingTitle = search.pendingTrackName.takeIfNotBlank()
    val pendingArtist = search.pendingTrackArtist.takeIfNotBlank()
    // Resolve each field independently so a partial pending state can never silently
    // drop the artist just because the title fell back to the video's own title.
    // The video item carries no artist, so artist can only come from pending metadata.
    val title = pendingTitle ?: item.title.takeIfNotBlank()
    val artist = pendingArtist
    return RemoteVideoSelection(
        youtubeId = youtubeId,
        title = title,
        artist = artist
    )
}

internal sealed interface SearchResultAddPlan {
    data class Add(val track: PlaylistTrack) : SearchResultAddPlan
    data class ShowMatches(val name: String, val artist: String, val duration: Double) : SearchResultAddPlan
}

// A result with a job is added by its job id; any other needs a YouTube match picked first.
internal fun searchResultAddPlan(item: RemoteMusicSearchItem): SearchResultAddPlan? {
    val name = item.name.takeIfNotBlank() ?: return null
    val artist = item.artist.orEmpty()
    val jobId = canonicalJobId(item.jobId)
    if (jobId != null) {
        return serverPlaylistTrack(jobId, name, artist, null)?.let(SearchResultAddPlan::Add)
    }
    val duration = item.duration ?: return null
    return SearchResultAddPlan.ShowMatches(name, artist, duration)
}

internal fun searchVideoPlaylistTrack(item: RemoteVideoSearchItem, search: SearchState): PlaylistTrack? {
    val selection = resolveRemoteVideoSelection(item, search) ?: return null
    return serverPlaylistTrack(selection.youtubeId, selection.title, selection.artist, null)
}

internal fun resolveTrackMeta(
    trackId: String,
    search: SearchState,
    favorites: List<FavoriteTrack>
): TrackMetadata {
    val canonicalTarget = canonicalTrackId(trackId) ?: trackId.trim().ifBlank {
        return TrackMetadata()
    }
    val feedMatch = sequenceOf(
        search.topSongs,
        search.trendingSongs,
        search.recentSongs
    )
        .flatten()
        .firstOrNull { item ->
            canonicalTrackId(trackIdFromRemoteSong(item)) == canonicalTarget ||
                canonicalTrackId(videoTrackIdFromRemoteSong(item)) == canonicalTarget
        }
    if (feedMatch != null) {
        return TrackMetadata(
            title = feedMatch.title.takeIfNotBlank(),
            artist = feedMatch.artist.takeIfNotBlank()
        )
    }
    val favoriteMatch = favorites.firstOrNull {
        canonicalTrackId(it.uniqueSongId) == canonicalTarget
    }
    if (favoriteMatch != null) {
        return TrackMetadata(
            title = favoriteMatch.title.takeIfNotBlank(),
            artist = favoriteMatch.artist.takeIfNotBlank()
        )
    }
    return TrackMetadata()
}

internal fun resolveTrackLoadMetadata(
    trackId: String,
    title: String?,
    artist: String?,
    search: SearchState,
    favorites: List<FavoriteTrack>
): TrackMetadata {
    val normalizedTitle = title.takeIfNotBlank()
    val normalizedArtist = artist.takeIfNotBlank()
    return if (normalizedTitle != null || normalizedArtist != null) {
        TrackMetadata(
            title = normalizedTitle,
            artist = normalizedArtist
        )
    } else {
        resolveTrackMeta(trackId, search, favorites)
    }
}

internal fun normalizedBaseUrlForComparison(value: String?): String {
    val trimmed = value?.trim().orEmpty()
    if (trimmed.isBlank()) {
        return ""
    }
    val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed.trimEnd('/')
    val scheme = parsed.scheme?.lowercase().orEmpty()
    val host = parsed.host?.lowercase()
    if (scheme.isBlank() || host.isNullOrBlank()) {
        return trimmed.trimEnd('/')
    }
    val port = if (parsed.port != -1) ":${parsed.port}" else ""
    val path = parsed.path?.trimEnd('/').orEmpty().let { normalizedPath ->
        if (normalizedPath.isBlank() || normalizedPath == "/") "" else normalizedPath
    }
    return "$scheme://$host$port$path"
}

internal fun hasBaseUrlServerChanged(previous: String?, next: String?): Boolean {
    return normalizedBaseUrlForComparison(previous) != normalizedBaseUrlForComparison(next)
}

internal fun shouldReuseLookupJob(response: TrackAnalysisResult?): Boolean {
    val jobId = canonicalJobId(response?.id)
    return response != null &&
        jobId != null
}

internal fun sleepTimerOptionForDurationMs(durationMs: Long?): SleepTimerOption {
    if (durationMs == null || durationMs <= 0L) {
        return SleepTimerOption.Off
    }
    return SleepTimerOption.entries.firstOrNull { option ->
        option.durationMs == durationMs
    } ?: SleepTimerOption.Off
}

internal fun resolveKnownJobIdForSource(
    state: UiState,
    sourceProvider: String,
    sourceId: String
): String? {
    val provider = sourceProviderFromRaw(sourceProvider) ?: return null
    val normalizedSourceId = sourceId.trim()
    if (normalizedSourceId.isBlank()) return null
    val matched = sequenceOf(
        state.search.topSongs,
        state.search.trendingSongs,
        state.search.recentSongs
    )
        .flatten()
        .firstOrNull { item ->
            sourceProviderFromRaw(item.sourceProvider) == provider &&
                item.sourceId?.trim() == normalizedSourceId
        } ?: return null
    return canonicalJobId(matched.id)
}

internal fun favoriteRemovalTrackIdsForDeletion(
    playback: PlaybackState,
    fallbackJobId: String? = null
): Set<String> {
    val trackIds = linkedSetOf<String>()

    fun addCanonical(raw: String?) {
        val canonical = canonicalTrackId(raw) ?: return
        trackIds += canonical
    }

    val youtubeId = playback.lastYouTubeId?.trim().orEmpty()
    if (youtubeId.isNotBlank()) {
        addCanonical(youtubeId)
    }

    val fallback = fallbackJobId?.trim().orEmpty()
    if (fallback.isNotBlank()) {
        addCanonical(canonicalJobId(fallback))
    }
    val lastJobId = playback.lastJobId?.trim().orEmpty()
    if (lastJobId.isNotBlank()) {
        addCanonical(canonicalJobId(lastJobId))
    }

    return trackIds
}

internal fun removeFavoritesForTrackIds(
    favorites: List<FavoriteTrack>,
    trackIds: Set<String>
): List<FavoriteTrack> {
    if (trackIds.isEmpty()) return favorites
    return favorites.filterNot { favorite ->
        val canonical = canonicalTrackId(favorite.uniqueSongId)
        canonical != null && canonical in trackIds
    }
}

private fun String?.takeIfNotBlank(): String? = this?.trim()?.takeIf { it.isNotBlank() }

private data class CrashContextKeys(
    val appMode: String,
    val playMode: String,
    val casting: String,
    val viz: String
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = AppPreferences(application)
    private val deleteTokens = DeleteTokenStore(
        load = { preferences.deleteTokens.first() },
        save = preferences::setDeleteTokens
    )
    private val serverGateway = createServerGateway(deleteTokens)
    private val hasNetwork get() = serverGateway.reachability.state.value.hasNetwork
    private val networkMonitor = startNetworkMonitor(application, serverGateway.reachability)
    private var probeInFlight: Pair<String, Deferred<Unit>>? = null
    private var skipProbe: Job? = null
    private var gatedSearch: Job? = null
    private val analytics = createAnalyticsGateway(application)
    private val diagnostics = createDiagnosticsGateway(application)
    // A dedicated token; the process-lived controller holds this ViewModel only through a parked focus start.
    private val controllerOwnerToken = Any()
    private val controller = PlaybackControllerHolder.get(application).also {
        it.attachOwner(controllerOwnerToken)
    }
    private val engine = controller.engine
    val spectrumTap: SpectrumTap = controller.player
    private val json = Json { ignoreUnknownKeys = true }
    private val localAnalysisService = LocalAnalysisService.create(application)
    private val loadingAudioFeedbackController = LoadingAudioFeedbackController(
        SoundPoolLoadingAudioFeedbackPlayer(application, viewModelScope)
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    /** Differs after process death, so screen state saved by an earlier instance is not restored. */
    val instanceId: Long = System.nanoTime()

    private var foregroundRecoveryInFlight = false
    private var castSelectionJob: Job? = null
    private var pendingExternalIntent: PendingExternalIntent? = null
    // Job id of a user-supplied track (upload or URL submission) awaiting auto-favorite once
    // its analysis is applied; cleared when a different server track load starts.
    private var pendingAutoFavoriteJobId: String? = null
    private var baseUrlLoaded = false

    // A listen link merges into the saved playlist, so it waits until that playlist has
    // been read and filtered for the stored app mode.
    private var savedPlaylistLoaded = false
    private var appModeLoaded = false

    // Two independent halves of the same story, reset together by resetServerConfigTracking():
    // whether this server has been asked yet, and what the answer is. They are not derivable from
    // each other — a cached config makes the state Loaded before any fetch goes out, and the fetch
    // still has to happen to catch a config the operator has since changed.
    private var appConfigFetchStarted = false
    private var serverConfigState = ServerConfigState.Pending
    private var savedPlaylist: SavedPlaylist = SavedPlaylist()
    private var lastCowbellBeatsPlayed = -1
    private val tabHistory = ArrayDeque<TabId>()
    private val castController = CastController(getApplication())
    private val castRelayClient = CastRelayClient()
    private val feedbackClient = FeedbackClient()
    private val castPlaybackCoordinator = CastPlaybackCoordinator(
        castController = castController,
        getState = { state.value },
        updateState = { updater -> _state.update(updater) },
        onCastUnavailable = ::notifyCastUnavailable,
        onSyncCastNotification = ::syncCastNotification,
        scope = viewModelScope,
        castRelayClient = castRelayClient,
        buildUploadSource = CastLocalUploadSourceFactory(::buildCastLocalUploadSource),
        relayBaseUrl = BuildConfig.RELAY_CAST_BASE_URL,
        hasDeleteToken = deleteTokens::hasToken
    )
    private val searchCoordinator = createRemoteSearchController(
        scope = viewModelScope,
        serverGateway = serverGateway,
        getState = { state.value },
        updateSearchState = ::updateSearchState,
        setSearchQuery = ::setSearchQuery,
        logError = { message, error -> AppLog.warn(TAG, message, error) },
        feedCacheDir = File(application.cacheDir, SERVER_TRACK_CACHE_DIR)
    )
    private val favoritesController = FavoritesController(
        scope = viewModelScope,
        serverGateway = serverGateway,
        preferences = preferences,
        getState = { state.value },
        updateState = { updater -> _state.update(updater) },
        showToast = ::showToast
    )
    private val audioLoadWakeLock = AudioLoadWakeLock(getApplication())
    private val playbackCoordinator = PlaybackCoordinator(
        application = getApplication(),
        scope = viewModelScope,
        serverGateway = serverGateway,
        controller = controller,
        engine = engine,
        json = json,
        getState = { state.value },
        updateState = { updater -> _state.update(updater) },
        updatePlaybackState = ::updatePlaybackState,
        deleteTokens = deleteTokens,
        onStableTrackLoaded = ::handleStableTrackLoaded,
        onAnalysisResultApplied = ::maybeAutoFavoriteUserSupplied,
        audioLoadHold = audioLoadWakeLock
    )
    private val swingCoordinator = SwingCoordinator(
        scope = viewModelScope,
        renderer = object : SwingRenderer {
            override fun hasSwingAudio(): Boolean = controller.player.hasSwingAudio()

            override fun renderSwing(
                beats: List<SwingBeat>,
                onProgress: (completed: Int, total: Int) -> Boolean
            ): Boolean = controller.player.renderSwing(beats, onProgress = onProgress)
        },
        getPlayback = { state.value.playback },
        updatePlayback = ::updatePlaybackState,
        setPlaybackBlocked = { blocked -> controller.audioModePreparing = blocked },
        pausePlayback = ::pauseForSwingRender,
        onReady = ::handleSwingReady,
        onFailed = ::handleSwingFailed,
        audioLoadHold = audioLoadWakeLock
    )
    private val wubMachineRemixRenderer = WubMachineRemixRenderer(
        sourcePlayer = controller.player,
        samples = DubstepSampleLibrary(application),
        controller = controller.wubMachine
    )
    private val wubMachineCoordinator = WubMachineCoordinator(
        scope = viewModelScope,
        renderer = object : WubMachineRenderer {
            override fun hasRemix(): Boolean = wubMachineRemixRenderer.hasRemix()

            override fun currentRemix(): WubRemix? = wubMachineRemixRenderer.currentRemix()

            override fun render(
                analysis: DubstepAnalysis,
                onProgress: (stage: WubRenderStage, completed: Int, total: Int) -> Boolean
            ): WubRemix? = wubMachineRemixRenderer.render(analysis, onProgress)
        },
        getAnalysis = { engine.getAnalysis()?.let(DubstepAnalysis::from) },
        getPlayback = { state.value.playback },
        updatePlayback = ::updatePlaybackState,
        setPlaybackBlocked = { blocked -> controller.audioModePreparing = blocked },
        pausePlayback = ::pauseForWubMachineRender,
        onReady = ::handleWubMachineReady,
        onFailed = ::handleWubMachineFailed,
        audioLoadHold = audioLoadWakeLock
    )
    private val remoteTrackLoadCoordinator = RemoteTrackLoadCoordinator(
        scope = viewModelScope,
        playbackCoordinator = playbackCoordinator,
        getState = { state.value },
        audioLoadHold = audioLoadWakeLock
    )
    private val localAnalysisCoordinator = LocalAnalysisCoordinator(
        scope = viewModelScope,
        application = getApplication(),
        localAnalysisService = localAnalysisService,
        controller = controller,
        playbackCoordinator = playbackCoordinator,
        castPlaybackCoordinator = castPlaybackCoordinator,
        getState = { state.value },
        updateState = { updater ->
            _state.update(updater)
            hydrateSavedPlaylistIfInactive()
        },
        applyActiveTab = { tab, record -> applyActiveTab(tabAfterListenReset(state.value, tab), record) },
        // warn (not error): these failures also reach
        // PlaybackCoordinator.setAnalysisError, which records the non-fatal.
        logError = { message, error -> AppLog.warn(TAG, message, error) },
        diagnostics = diagnostics,
        audioLoadHold = audioLoadWakeLock
    )
    private val exportCoordinator = ExportCoordinator(
        scope = viewModelScope,
        application = getApplication(),
        controller = controller,
        getState = { state.value },
        updateState = { updater -> _state.update(updater) },
        audioLoadHold = audioLoadWakeLock,
        logError = { message, error -> AppLog.error(TAG, message, error) }
    )
    private val tuningCoordinator = TuningCoordinator(
        engine = engine,
        engineGate = controller.engineGate,
        preferences = preferences,
        playbackCoordinator = playbackCoordinator,
        castPlaybackCoordinator = castPlaybackCoordinator,
        getState = { state.value },
        updateState = { updater -> _state.update(updater) },
        randomBranchDeltaPercentScale = RANDOM_BRANCH_DELTA_PERCENT_SCALE,
        persistLocalTrackTuning = { localId, params -> localAnalysisService.saveTuning(localId, params) },
        readSavedTuningParams = {
            val current = state.value
            localTrackTuningId(current)?.let { localAnalysisService.readSavedTuning(it) }
                ?: currentPlaylistServerTrackTuningParams(current)
        },
        onTuningCommitted = ::captureActivePlaylistTrackSettings
    )
    private val castSessionCoordinator = CastSessionCoordinator(
        controller = controller,
        castPlaybackCoordinator = castPlaybackCoordinator,
        playbackCoordinator = playbackCoordinator,
        cancelServerTrackLoad = remoteTrackLoadCoordinator::cancel,
        castPendingSource = { pending ->
            loadTrackBySource(
                sourceProvider = SOURCE_PROVIDER_YOUTUBE,
                sourceId = pending.youtubeId,
                title = pending.title,
                artist = pending.artist,
                tuningParams = pending.tuningParams,
                ignoreLoadingLock = true
            )
        },
        isLocalAnalysisRunning = { localAnalysisCoordinator.isAnalysisRunning() },
        getState = { state.value },
        updateState = { updater -> _state.update(updater) },
        applyActiveTab = { tab, record -> applyActiveTab(tabAfterListenReset(state.value, tab), record) },
        syncCastNotification = ::syncCastNotification
    )
    private val listenLinkCoordinator = ListenLinkCoordinator(
        engineTuningParams = playbackCoordinator::buildTuningParamsString,
        getState = { state.value },
        setPlaybackMode = ::setPlaybackMode,
        loadTrackById = ::loadTrackByIdFromListenLink
    )
    private val appLifecycleCoordinator = AppLifecycleCoordinator(
        scope = viewModelScope,
        serverGateway = serverGateway,
        controller = controller,
        playbackCoordinator = playbackCoordinator,
        localAnalysisCoordinator = localAnalysisCoordinator,
        cancelServerTrackLoad = remoteTrackLoadCoordinator::cancel,
        updateState = { updater -> _state.update(updater) },
        isDebugBuild = BuildConfig.DEBUG,
        currentVersionName = BuildConfig.VERSION_NAME,
        githubRepoOwner = GITHUB_REPO_OWNER,
        githubRepoName = GITHUB_REPO_NAME
    )
    private val playbackServiceEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                PlaybackBroadcasts.ACTION_SLEEP_TIMER_EXPIRED -> {
                    handleSleepTimerExpired()
                }
                PlaybackBroadcasts.ACTION_PLAYBACK_STATE_CHANGED -> {
                    handleLocalPlaybackStateChanged()
                }
                PlaybackBroadcasts.ACTION_PLAYLIST_PREVIOUS -> {
                    skipToPreviousPlaylistTrack()
                }
                PlaybackBroadcasts.ACTION_PLAYLIST_NEXT -> {
                    skipToNextPlaylistTrack()
                }
                PlaybackBroadcasts.ACTION_CLOSE_FULLSCREEN -> {
                    closeFullscreenVisualization()
                }
                PlaybackBroadcasts.ACTION_RETRY_FAILED_LOAD -> {
                    when (transportRetryPressAction(state.value.playback)) {
                        TransportRetryPressAction.ResumePlayback -> togglePlayback()
                        TransportRetryPressAction.RetryLoad -> retryFailedLoad()
                    }
                }
            }
        }
    }

    init {
        val playbackServiceEvents = IntentFilter().apply {
            addAction(PlaybackBroadcasts.ACTION_SLEEP_TIMER_EXPIRED)
            addAction(PlaybackBroadcasts.ACTION_PLAYBACK_STATE_CHANGED)
            addAction(PlaybackBroadcasts.ACTION_PLAYLIST_PREVIOUS)
            addAction(PlaybackBroadcasts.ACTION_PLAYLIST_NEXT)
            addAction(PlaybackBroadcasts.ACTION_CLOSE_FULLSCREEN)
            addAction(PlaybackBroadcasts.ACTION_RETRY_FAILED_LOAD)
        }
        ContextCompat.registerReceiver(
            getApplication(),
            playbackServiceEventReceiver,
            playbackServiceEvents,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // Cast statuses check tokens without suspending, so the saved ones are read up front.
        viewModelScope.launch { deleteTokens.prune() }
        // Crash-context keys are derived from state in one place rather than at
        // each mutation site, so every writer of these fields is covered.
        viewModelScope.launch {
            state.map { current ->
                CrashContextKeys(
                    appMode = when (current.appMode) {
                        AppMode.Local -> "local"
                        AppMode.Server -> "server"
                        null -> "unset"
                    },
                    playMode = analyticsPlayMode(current.playback.playMode),
                    casting = current.playback.isCasting.toString(),
                    viz = visualizationIds.getOrNull(current.playback.activeVizIndex).orEmpty()
                )
            }.distinctUntilChanged().collect { keys ->
                diagnostics.setCrashKey("app_mode", keys.appMode)
                diagnostics.setCrashKey("play_mode", keys.playMode)
                diagnostics.setCrashKey("casting", keys.casting)
                diagnostics.setCrashKey("viz", keys.viz)
            }
        }
        // Swing renders follow state rather than individual call sites, so every
        // way a track, mode or cast session can change is covered.
        viewModelScope.launch {
            state.map { it.playback.swingRenderKey() }.distinctUntilChanged().collect {
                swingCoordinator.sync()
                syncPlaybackServiceSession()
            }
        }
        viewModelScope.launch {
            state.map { it.playback.wubRenderKey() }.distinctUntilChanged().collect {
                wubMachineCoordinator.sync()
                syncPlaybackServiceSession()
            }
        }
        viewModelScope.launch {
            var wasOffline = false
            combine(
                serverGateway.reachability.state.map { it.offline to it.hasNetwork }.distinctUntilChanged(),
                playbackCoordinator.serverTrackCacheIndex.snapshot
            ) { network, snapshot -> network to snapshot }.collect { (network, snapshot) ->
                val (offline, hasNetwork) = network
                _state.update { it.copy(offline = offline, hasNetwork = hasNetwork, serverTrackCache = snapshot) }
                // Playlist next/previous in the media session follow track availability.
                syncPlaybackServiceSession()
                // Feeds and config that failed while offline load again once the server is back.
                if (wasOffline && !offline) maybeRefreshServerDataForCurrentState()
                wasOffline = offline
            }
        }
        viewModelScope.launch {
            serverGateway.reachability.networkReturned.collectLatest {
                probeThen {}
                // A network can arrive before DNS or captive-portal checks let a request through.
                delay(NETWORK_RETURN_REPROBE_DELAY_MS)
                if (state.value.offline) probeThen {}
            }
        }
        viewModelScope.launch {
            preferences.appMode.collect { mode ->
                val effectiveMode = if (BuildConfig.SERVER_MODE_AVAILABLE) {
                    mode
                } else {
                    AppMode.Local
                }
                _state.update { current ->
                    val nextActiveTab = coerceTabForMode(effectiveMode, current.activeTab)
                    current.copy(
                        appMode = effectiveMode,
                        activeTab = nextActiveTab,
                        showAppModeGate = shouldShowAppModeGate(effectiveMode),
                        showBaseUrlPrompt = shouldShowBaseUrlPrompt(effectiveMode, current.baseUrl),
                        castEnabled = resolveCastEnabled(effectiveMode, relayConfigured)
                    )
                }
                appModeLoaded = true
                hydrateSavedPlaylistIfInactive()
                maybeRefreshServerDataForCurrentState()
                maybeShowAutomaticWhatsNew()
                consumePendingExternalIntentIfReady()
            }
        }
        viewModelScope.launch {
            preferences.baseUrl.collect { url ->
                serverGateway.reachability.onServerChanged(url.orEmpty())
                _state.update { current ->
                    val mode = current.appMode
                    current.copy(
                        baseUrl = url.orEmpty(),
                        showBaseUrlPrompt = shouldShowBaseUrlPrompt(mode, url.orEmpty()),
                        castEnabled = resolveCastEnabled(mode, relayConfigured)
                    )
                }
                baseUrlLoaded = true
                maybeRefreshServerDataForCurrentState()
                consumePendingExternalIntentIfReady()
            }
        }
        viewModelScope.launch {
            preferences.adminKey.collect { key ->
                _state.update { current ->
                    current.copy(adminKey = key.orEmpty())
                }
            }
        }
        viewModelScope.launch {
            // Read once: after that the controller owns the list and writes each change to storage.
            favoritesController.onStored(preferences.favorites.first(), preferences.favoritesSyncBase.first())
        }
        viewModelScope.launch {
            preferences.favoritesSyncCode.distinctUntilChanged().collect { code ->
                _state.update { it.copy(favoritesSyncCode = code) }
                favoritesController.maybeHydrateFavoritesFromSync()
            }
        }
        viewModelScope.launch {
            preferences.savedPlaylist.collect { saved ->
                savedPlaylist = saved
                savedPlaylistLoaded = true
                hydrateSavedPlaylistIfInactive()
                consumePendingExternalIntentIfReady()
            }
        }
        viewModelScope.launch {
            preferences.whatsNewVersionCode.collect { versionCode ->
                _state.update {
                    it.copy(
                        whatsNewVersionCodeLoaded = true,
                        lastShownWhatsNewVersionCode = versionCode
                    )
                }
                maybeShowAutomaticWhatsNew()
            }
        }
        viewModelScope.launch {
            preferences.appConfig.collect { config ->
                applyAppConfig(config)
                consumePendingExternalIntentIfReady()
            }
        }
        viewModelScope.launch {
            preferences.themeMode.collect { mode ->
                _state.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            preferences.activeVizIndex.savedOrCastMirrored().collect { index ->
                val resolvedIndex = if (index in 0 until visualizationCount) {
                    index
                } else {
                    defaultVisualizationIndex
                }
                _state.update {
                    it.copy(playback = it.playback.copy(activeVizIndex = resolvedIndex))
                }
            }
        }
        viewModelScope.launch {
            preferences.favoritesSortKey.collect { raw ->
                val sortKey = favoriteSortKeyFromString(raw)
                _state.update { it.copy(favoritesSortKey = sortKey) }
            }
        }
        viewModelScope.launch {
            preferences.favoritesSortDirection.collect { raw ->
                val sortDirection = favoriteSortDirectionFromString(raw)
                _state.update { it.copy(favoritesSortDirection = sortDirection) }
            }
        }
        viewModelScope.launch {
            preferences.localAnalysisSortKey.collect { raw ->
                val sortKey = favoriteSortKeyFromString(raw)
                _state.update { it.copy(localAnalysisSortKey = sortKey) }
            }
        }
        viewModelScope.launch {
            preferences.localAnalysisSortDirection.collect { raw ->
                val sortDirection = favoriteSortDirectionFromString(raw)
                _state.update { it.copy(localAnalysisSortDirection = sortDirection) }
            }
        }
        viewModelScope.launch {
            preferences.canonizerFinishOutSong.collect { enabled ->
                controller.autocanonizer.setFinishOutSong(enabled)
                _state.update {
                    it.copy(
                        playback = it.playback.copy(canonizerFinishOutSong = enabled)
                    )
                }
            }
        }
        viewModelScope.launch {
            preferences.wubMachineLoop.collect { enabled ->
                controller.wubMachine.setLoop(enabled)
                _state.update {
                    it.copy(
                        playback = it.playback.copy(
                            wubMachine = it.playback.wubMachine.copy(loop = enabled)
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            preferences.spectrumEnabled.savedOrCastMirrored().collect { enabled ->
                _state.update { it.copy(playback = it.playback.copy(spectrumEnabled = enabled)) }
            }
        }
        viewModelScope.launch {
            preferences.highlightAnchorBranch.savedOrCastMirrored().collect { enabled ->
                _state.update {
                    it.copy(
                        tuning = it.tuning.copy(highlightAnchorBranch = enabled)
                    )
                }
            }
        }
        viewModelScope.launch {
            preferences.highlightUpcomingJump.savedOrCastMirrored().collect { enabled ->
                _state.update { it.copy(tuning = it.tuning.copy(highlightUpcomingJump = enabled)) }
            }
        }
        viewModelScope.launch {
            preferences.loadingAudioFeedback.collect { enabled ->
                _state.update { it.copy(loadingAudioFeedbackEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            preferences.castDebugOverlay.collect { enabled ->
                _state.update { it.copy(castDebugOverlayEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            state.collect { current ->
                loadingAudioFeedbackController.update(
                    enabled = current.loadingAudioFeedbackEnabled,
                    loading = shouldPlayLoadingAudioFeedback(current),
                    failureMessage = current.playback.analysisErrorMessage
                )
            }
        }
        viewModelScope.launch {
            SleepTimer.state.collect { status ->
                val selectedOption = sleepTimerOptionForDurationMs(status.configuredDurationMs)
                val remainingMs = status.remainingMs.coerceAtLeast(0L)
                _state.update {
                    it.copy(
                        sleepTimer = SleepTimerUiState(
                            selectedOption = selectedOption,
                            remainingMs = remainingMs,
                            isActive = status.isActive
                        )
                    )
                }
            }
        }
        engine.onUpdate { engineState ->
            val currentPlayback = state.value.playback
            if (currentPlayback.playMode != PlaybackMode.Jukebox) {
                return@onUpdate
            }
            val currentBeatIndex = engineState.currentBeatIndex
            if (
                shouldScheduleCowbellBeat(
                    playMode = currentPlayback.playMode,
                    audioMode = currentPlayback.jukeboxAudioMode,
                    isCasting = currentPlayback.isCasting,
                    currentBeatIndex = currentBeatIndex,
                    beatsPlayed = engineState.beatsPlayed,
                    lastScheduledBeatsPlayed = lastCowbellBeatsPlayed
                )
            ) {
                lastCowbellBeatsPlayed = engineState.beatsPlayed
                val beats = currentPlayback.vizData?.beats
                val beat = beats?.getOrNull(currentBeatIndex)
                if (beat != null) {
                    controller.handleCowbellBeatEnter(
                        beatIndex = currentBeatIndex,
                        beat = beat,
                        nextBeat = beats.getOrNull(currentBeatIndex + 1),
                        playbackRate = controller.player.getPlaybackRate()
                    )
                }
            }
            val lastJumpFrom = engineState.lastJumpFromIndex
            val jumpLine = jumpLineForEngineState(engineState, SystemClock.elapsedRealtime())
            _state.update {
                it.copy(
                    playback = it.playback.copy(
                        beatsPlayed = engineState.beatsPlayed,
                        currentBeatIndex = currentBeatIndex,
                        beatVisits = engineState.beatVisits,
                        lastJumpFromIndex = lastJumpFrom,
                        jumpLine = jumpLine,
                        upcomingJump = engineState.upcomingJump
                    )
                )
            }
        }
        controller.autocanonizer.setOnBeat { index, _, forcedOtherIndex, cursorTimes ->
            if (state.value.playback.playMode != PlaybackMode.Autocanonizer) {
                return@setOnBeat
            }
            val tileOverrides = controller.autocanonizer.getTileColorOverrides()
            _state.update {
                it.copy(
                    playback = it.playback.copy(
                        beatsPlayed = index + 1,
                        currentBeatIndex = index,
                        canonizerOtherIndex = forcedOtherIndex,
                        canonizerTileColorOverrides = tileOverrides,
                        autocanonizer = it.playback.autocanonizer.withCursorTimes(
                            mainSeconds = cursorTimes.mainSeconds,
                            otherSeconds = cursorTimes.otherSeconds
                        ),
                        lastJumpFromIndex = null,
                        jumpLine = null
                    )
                )
            }
        }
        controller.autocanonizer.setOnEnded {
            if (state.value.playback.playMode != PlaybackMode.Autocanonizer) {
                return@setOnEnded
            }
            controller.stopExternalPlayback()
            playbackCoordinator.stopListenTimer()
            playbackCoordinator.updateListenTimeDisplay()
            _state.update {
                it.copy(
                    playback = playbackStateAfterAutocanonizerStop(it.playback)
                )
            }
            advancePlaylistAfterTrackEnd(PlaybackMode.Autocanonizer)
        }
        controller.wubMachine.setOnTick { seconds ->
            if (state.value.playback.playMode != PlaybackMode.WubMachine) {
                return@setOnTick
            }
            _state.update {
                it.copy(
                    playback = it.playback.copy(
                        wubMachine = it.playback.wubMachine.copy(positionSeconds = seconds)
                    )
                )
            }
        }
        controller.wubMachine.setOnEnded {
            if (state.value.playback.playMode != PlaybackMode.WubMachine) {
                return@setOnEnded
            }
            controller.stopExternalPlayback()
            playbackCoordinator.stopListenTimer()
            playbackCoordinator.updateListenTimeDisplay()
            _state.update {
                it.copy(
                    playback = it.playback.copy(
                        isRunning = false,
                        isPaused = false,
                        wubMachine = it.playback.wubMachine.copy(positionSeconds = 0.0)
                    )
                )
            }
            advancePlaylistAfterTrackEnd(PlaybackMode.WubMachine)
        }

        playbackCoordinator.restorePlaybackState()
        localAnalysisCoordinator.refreshLocalCachedTracks()
        checkForAppUpdateOnce()
    }

    override fun onCleared() {
        networkMonitor.close()
        remoteTrackLoadCoordinator.cancel()
        // The playback controller outlives this view model, so its play block
        // must not be left set by a render that dies with the scope.
        swingCoordinator.close()
        wubMachineCoordinator.close()
        cancelCastSelection()
        localAnalysisCoordinator.cancelLocalAnalysisInternal(showCancelledMessage = false)
        runCatching {
            getApplication<Application>().unregisterReceiver(playbackServiceEventReceiver)
        }
        super.onCleared()
        loadingAudioFeedbackController.release()
        playbackCoordinator.onCleared()
        controller.detachOwner(controllerOwnerToken)
    }

    private fun handleSleepTimerExpired() {
        playbackCoordinator.stopListenTimer()
        playbackCoordinator.updateListenTimeDisplay()
        _state.update {
            it.copy(
                playback = if (it.playback.playMode == PlaybackMode.Autocanonizer) {
                    playbackStateAfterAutocanonizerStop(it.playback)
                } else {
                    it.playback.copy(
                        isRunning = false,
                        isPaused = false,
                        canonizerOtherIndex = null
                    )
                }
            )
        }
        if (state.value.playback.isCasting) {
            syncCastNotification()
        } else {
            syncPlaybackServiceSession()
        }
    }

    private fun handleLocalPlaybackStateChanged() {
        val playback = state.value.playback
        if (playback.isCasting) {
            return
        }
        val isRunning = controller.isPlaying()
        val isPaused = controller.isPaused()
        if (isRunning) {
            playbackCoordinator.clearAnalysisErrorForPlaybackStart()
            playbackCoordinator.startListenTimer()
        } else {
            playbackCoordinator.stopListenTimer()
        }
        playbackCoordinator.updateListenTimeDisplay()
        _state.update {
            it.copy(
                playback = when {
                    it.playback.playMode == PlaybackMode.Autocanonizer &&
                        !isRunning &&
                        !isPaused -> playbackStateAfterAutocanonizerStop(it.playback)
                    else -> it.playback.copy(
                        isRunning = isRunning,
                        isPaused = isPaused,
                        canonizerOtherIndex = if (isRunning || isPaused) {
                            it.playback.canonizerOtherIndex
                        } else {
                            null
                        }
                    )
                }
            )
        }
        syncPlaybackServiceSession()
    }

    fun onHostStarted() {
        if (state.value.offline) probeThen {}
        if (foregroundRecoveryInFlight) {
            return
        }
        foregroundRecoveryInFlight = true
        viewModelScope.launch {
            try {
                recoverLoadingStateOnForeground()
            } finally {
                foregroundRecoveryInFlight = false
            }
        }
    }

    fun setBaseUrl(url: String) {
        val trimmedUrl = url.trim()
        val current = state.value
        val mode = current.appMode
        val serverChanged = hasBaseUrlServerChanged(current.baseUrl, trimmedUrl)
        serverGateway.reachability.onServerChanged(trimmedUrl)
        val didServerChange = mode == AppMode.Server && serverChanged
        if (didServerChange) {
            resetRuntimeForServerSwitch(trimmedUrl)
        } else {
            _state.update {
                it.copy(
                    baseUrl = trimmedUrl,
                    showBaseUrlPrompt = shouldShowBaseUrlPrompt(it.appMode, trimmedUrl),
                    castEnabled = resolveCastEnabled(mode, relayConfigured)
                )
            }
        }
        consumePendingExternalIntentIfReady()
        viewModelScope.launch {
            preferences.setBaseUrl(trimmedUrl)
            if (didServerChange) {
                favoritesController.updateFavorites(emptyList(), sync = false)
                preferences.setFavoritesSyncCode(null)
            }
            // In every mode: a cached config must not outlive the server that sent it.
            if (serverChanged) {
                preferences.clearAppConfig()
            }
            if (state.value.appMode == AppMode.Server) {
                delay(100)
                refreshTopSongs()
            }
        }
    }

    fun setAdminKey(key: String) {
        val trimmedKey = key.trim()
        _state.update { it.copy(adminKey = trimmedKey) }
        viewModelScope.launch {
            preferences.setAdminKey(trimmedKey)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        // Only user picks land here; preference hydration flows through the
        // preferences.themeMode collector instead, so restoring a saved theme never logs.
        analytics.logTheme(analyticsThemeValue(mode))
        viewModelScope.launch {
            preferences.setThemeMode(mode)
        }
    }

    fun setLoadingAudioFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setLoadingAudioFeedback(enabled)
        }
    }

    fun setCastDebugOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setCastDebugOverlay(enabled)
        }
    }

    fun startLocalAnalysis(uri: Uri, displayName: String?) {
        if (blockPlaybackChangeWhileLoading()) return
        analytics.logUpload("file")
        beginOutsideSelection()
        localAnalysisCoordinator.startLocalAnalysis(uri, displayName?.let(::titleFromFileName))
    }

    fun openCachedLocalTrack(localId: String) {
        if (blockPlaybackChangeWhileLoading()) return
        beginOutsideSelection()
        localAnalysisCoordinator.openCachedLocalTrack(localId)
    }

    fun deleteCachedLocalTrack(localId: String) {
        val trackId = localId.trim()
            .takeIf { it.isNotBlank() }
        if (trackId != null) {
            val favorites = state.value.favorites
            val updated = removeFavoritesForTrackIds(favorites, setOf(trackId))
            if (updated.size != favorites.size) {
                favoritesController.updateFavorites(updated)
            }
            val playlist = state.value.playlist
            val trimmed = playlist.withoutDeletedLocalTrack(trackId)
            if (trimmed != playlist) {
                updatePlaylistState { trimmed }
                syncPlaybackServiceSession()
            }
        }
        localAnalysisCoordinator.deleteCachedLocalTrack(localId)
    }

    fun dismissLocalCachedTrackErrorDialog() {
        localAnalysisCoordinator.dismissLocalCachedTrackErrorDialog()
    }

    fun cancelLocalAnalysis() {
        localAnalysisCoordinator.cancelLocalAnalysis()
    }

    fun startExport(durationSeconds: Int) {
        exportCoordinator.startExport(durationSeconds)
    }

    fun cancelExport() {
        exportCoordinator.cancelExport()
    }

    fun consumeExportResult() {
        exportCoordinator.consumeExportResult()
    }

    fun retryCastLoad() {
        castPlaybackCoordinator.retryLastCastRequest()
    }

    fun setAppMode(mode: AppMode) {
        if (state.value.appMode == mode) return
        resetRuntimeForModeChange(mode)
        viewModelScope.launch {
            preferences.setAppMode(mode)
        }
        maybeRefreshServerDataForCurrentState()
    }

    fun completeAppModeOnboarding(mode: AppMode, baseUrl: String) {
        if (mode == AppMode.Server) {
            setBaseUrl(baseUrl)
        }
        setAppMode(mode)
    }

    fun setActiveTab(tabId: TabId) {
        val resolvedTab = coerceTabForMode(state.value.appMode, tabId)
        if (resolvedTab == TabId.Top && state.value.activeTab == TabId.Top) {
            setTopSongsTab(TopSongsTab.TopSongs)
            return
        }
        if (resolvedTab == TabId.Search && state.value.activeTab == TabId.Search) {
            setSearchPanelTab(SearchPanelTab.Search)
            return
        }
        applyActiveTab(resolvedTab, recordHistory = true)
    }

    fun navigateBack(): Boolean {
        val current = state.value
        val previous = popBackTab(tabHistory, current.activeTab, current.twoPane) ?: return false
        applyActiveTab(previous, recordHistory = false)
        return true
    }

    fun setTwoPane(twoPane: Boolean) {
        val current = state.value
        if (current.twoPane == twoPane) return
        if (twoPane) {
            // The tab changes while twoPane is still false, so no state shows Play in two-pane mode.
            applyActiveTab(
                tabForTwoPaneEntry(current.appMode, current.activeTab, tabHistory),
                recordHistory = false
            )
            _state.update { it.copy(twoPane = true) }
            return
        }
        _state.update { it.copy(twoPane = false) }
        applyActiveTab(tabForNarrowEntry(state.value), recordHistory = true)
    }

    fun setTopSongsTab(tab: TopSongsTab) {
        _state.update { it.copy(topSongsTab = tab) }
        searchCoordinator.onTopSongsTabSelected(tab)
    }

    fun setSearchPanelTab(tab: SearchPanelTab) {
        _state.update {
            it.copy(
                searchPanelTab = coerceSearchPanelTab(
                    tab = tab,
                    allowUserUrl = it.allowUserUrl,
                    allowUserUpload = it.allowUserUpload
                )
            )
        }
    }

    fun refreshFavoritesFromSync() {
        whenServerReachable(favoritesController::refreshFavoritesFromSync)
    }

    fun createFavoritesSyncCode() {
        favoritesController.createFavoritesSyncCode()
    }

    suspend fun fetchFavoritesPreview(code: String): List<FavoriteTrack>? {
        return favoritesController.fetchFavoritesPreview(code)
    }

    fun applyFavoritesSync(code: String, favorites: List<FavoriteTrack>) {
        favoritesController.applyFavoritesSync(code, favorites)
    }

    private fun applyActiveTab(tabId: TabId, recordHistory: Boolean) {
        val resolvedTab = tabForLayout(coerceTabForMode(state.value.appMode, tabId), state.value)
        if (shouldCancelLocalAnalysisOnTabChange(
                mode = state.value.appMode,
                isLocalAnalysisRunning = localAnalysisCoordinator.isAnalysisRunning(),
                targetTab = resolvedTab
            )
        ) {
            localAnalysisCoordinator.cancelLocalAnalysisInternal(showCancelledMessage = true)
        }
        val current = state.value.activeTab
        if (resolvedTab == current) return
        if (recordHistory && tabHistory.lastOrNull() != current) {
            tabHistory.addLast(current)
        }
        _state.update { it.copy(activeTab = resolvedTab) }
        if (resolvedTab == TabId.Top) {
            // The sub-tab selection survives navigation, so refresh whichever feed it points at.
            searchCoordinator.onTopSongsTabSelected(state.value.topSongsTab)
        }
        if (resolvedTab == TabId.Input) {
            localAnalysisCoordinator.refreshLocalCachedTracks()
        }
        if (resolvedTab != TabId.Play) {
            _state.update { it.copy(playback = it.playback.copy()) }
        }
    }

    /**
     * Apply a server config to the state that gates favorites and user sources. A null config is the
     * "nothing known" answer and closes every user-source door. Applied both from the preference
     * flow and directly by the fetch, so a caller that acts on [serverConfigState] right after a
     * successful fetch already sees the matching flags.
     */
    private suspend fun applyAppConfig(config: ServerAppConfig?) {
        if (config != null) {
            serverConfigState = ServerConfigState.Loaded
        }
        val maxFavorites = sanitizeMaxFavorites(config?.maxFavorites)
        val currentFavorites = state.value.favorites
        val normalizedFavorites = favoritesController.normalizeFavorites(
            items = currentFavorites,
            maxFavorites = maxFavorites
        )
        val allowUserUrl = config?.allowUserUrl ?: false
        val allowUserUpload = config?.allowUserUpload ?: false
        _state.update {
            it.copy(
                allowFavoritesSync = config?.allowFavoritesSync ?: false,
                allowTrackReports = config?.allowTrackReports ?: false,
                maxFavorites = maxFavorites,
                // With no config the server limit is unknown, so the list is not cut.
                favorites = if (config == null) it.favorites else normalizedFavorites,
                maxTrackLengthMinutes = config?.maxTrackLength,
                allowUserUrl = allowUserUrl,
                allowUserUpload = allowUserUpload,
                maxUploadSizeBytes = config?.maxUploadSize,
                allowedUploadExts = config?.allowedUploadExts ?: emptyList(),
                feedbackForm = parseFeedbackForm(config?.feedbackForm ?: BuildConfig.FEEDBACK_FORM),
                searchPanelTab = coerceSearchPanelTab(
                    tab = it.searchPanelTab,
                    allowUserUrl = allowUserUrl,
                    allowUserUpload = allowUserUpload
                )
            )
        }
        if (config != null && normalizedFavorites != currentFavorites) {
            favoritesController.updateFavorites(normalizedFavorites, sync = false)
        }
        if (config != null) {
            favoritesController.maybeHydrateFavoritesFromSync()
        }
    }

    /** Forget everything known about a server's config, so the next one is asked from scratch. */
    private fun resetServerConfigTracking() {
        appConfigFetchStarted = false
        serverConfigState = ServerConfigState.Pending
    }

    private fun maybeRefreshServerDataForCurrentState() {
        val currentState = state.value
        if (currentState.appMode != AppMode.Server) return
        val baseUrl = currentState.baseUrl
        if (baseUrl.isBlank()) return
        if (!appConfigFetchStarted) {
            appConfigFetchStarted = true
            viewModelScope.launch {
                val config = runCatching { serverGateway.getAppConfig(baseUrl) }.getOrNull()
                if (hasBaseUrlServerChanged(baseUrl, state.value.baseUrl)) return@launch
                // The config is settled either way: a success is applied here rather than awaited
                // from the preference flow, so anything released below reads the fetched flags; a
                // failure leaves whatever was already cached as the answer, which keeps a shared
                // track from waiting forever on an unreachable server.
                if (config != null) {
                    runCatching { preferences.setAppConfig(config) }
                    applyAppConfig(config)
                } else {
                    // A later refresh, such as the one after a successful probe, asks again.
                    appConfigFetchStarted = false
                    if (serverConfigState == ServerConfigState.Pending) serverConfigState = ServerConfigState.Missing
                }
                consumePendingExternalIntentIfReady()
            }
        }
        searchCoordinator.maybeRefreshForState(currentState)
        favoritesController.maybeHydrateFavoritesFromSync()
    }

    private fun resetRuntimeForModeChange(targetMode: AppMode) {
        remoteTrackLoadCoordinator.cancel()
        cancelCastSelection()
        localAnalysisCoordinator.cancelLocalAnalysisInternal(showCancelledMessage = false)
        gatedSearch?.cancel()
        searchCoordinator.resetRuntimeState()
        resetServerConfigTracking()
        tabHistory.clear()

        if (targetMode == AppMode.Local || state.value.playback.isCasting) {
            runCatching { castPlaybackCoordinator.endSession() }
        }
        castPlaybackCoordinator.resetStatusListener()
        playbackCoordinator.resetForNewTrack()
        controller.player.clear()
        controller.setTrackMeta(null, null)

        _state.update { current ->
            stateAfterModeChangeReset(
                current = current,
                targetMode = targetMode,
                castEnabled = resolveCastEnabled(targetMode, relayConfigured)
            )
        }
    }

    private fun resetRuntimeForServerSwitch(nextBaseUrl: String) {
        remoteTrackLoadCoordinator.cancel()
        cancelCastSelection()
        gatedSearch?.cancel()
        searchCoordinator.resetRuntimeState()
        favoritesController.resetRuntimeState()
        resetServerConfigTracking()
        tabHistory.clear()

        stopCasting()
        clearPlaylistState()
        castPlaybackCoordinator.resetStatusListener()
        playbackCoordinator.resetForNewTrack()
        playbackCoordinator.clearCache()
        controller.player.clear()
        controller.setTrackMeta(null, null)

        _state.update { current ->
            val mode = current.appMode
            current.copy(
                baseUrl = nextBaseUrl,
                showBaseUrlPrompt = shouldShowBaseUrlPrompt(mode, nextBaseUrl),
                castEnabled = resolveCastEnabled(mode, relayConfigured),
                activeTab = TabId.Top,
                topSongsTab = TopSongsTab.TopSongs,
                searchPanelTab = SearchPanelTab.Search,
                favorites = emptyList(),
                favoritesSyncCode = null,
                allowFavoritesSync = false,
                allowTrackReports = false,
                feedbackForm = null,
                maxTrackLengthMinutes = null,
                trackLengthLimitErrorMessage = null,
                favoritesSyncLoading = false,
                listenFavoriteToggleInFlight = false,
                search = SearchState(),
                playback = PlaybackState(
                    activeVizIndex = current.playback.activeVizIndex,
                    spectrumEnabled = current.playback.spectrumEnabled
                ),
                playlist = JukeboxPlaylistState()
            )
        }
    }

    private fun updateSearchState(transform: (SearchState) -> SearchState) {
        _state.update { it.copy(search = transform(it.search)) }
    }

    private fun setSearchQuery(value: String) {
        updateSearchState { it.copy(query = value) }
    }

    private fun clearSearchSelectionState() {
        updateSearchState(::resetSearchStateAfterTrackSelection)
    }

    private fun updatePlaybackState(transform: (PlaybackState) -> PlaybackState) {
        _state.update { it.copy(playback = transform(it.playback)) }
    }

    private fun persistSavedPlaylist(playlist: JukeboxPlaylistState) {
        val saved = mergedSavedPlaylist(savedPlaylist, playlist, state.value.appMode)
        savedPlaylist = saved
        viewModelScope.launch {
            preferences.setSavedPlaylist(saved)
        }
    }

    private fun savedPlaylistStateForCurrentMode(current: UiState): JukeboxPlaylistState {
        return restoredSavedPlaylistState(
            saved = savedPlaylist,
            appMode = current.appMode,
            localCachedTracks = current.localCachedTracks
        )
    }

    private fun hydrateSavedPlaylistIfInactive() {
        val current = state.value
        if (current.playlist.isActive()) {
            return
        }
        val savedPlaylist = savedPlaylistStateForCurrentMode(current)
        if (current.playlist == savedPlaylist) {
            return
        }
        _state.update {
            it.copy(playlist = savedPlaylist)
        }
    }

    private fun updatePlaylistState(
        transform: (JukeboxPlaylistState) -> JukeboxPlaylistState
    ) {
        val before = state.value.playlist
        val after = transform(before)
        if (after == before) {
            return
        }
        _state.update {
            it.copy(playlist = after)
        }
        if (after.tracks != before.tracks || after.persistedLastIndex() != before.persistedLastIndex()) {
            persistSavedPlaylist(after)
        }
    }

    private fun clearPlaylistState() {
        val cleared = mergedSavedPlaylist(savedPlaylist, JukeboxPlaylistState(), state.value.appMode)
        if (state.value.playlist == JukeboxPlaylistState() && cleared == savedPlaylist) {
            return
        }
        savedPlaylist = cleared
        _state.update {
            it.copy(playlist = JukeboxPlaylistState())
        }
        viewModelScope.launch {
            preferences.setSavedPlaylist(cleared)
        }
    }

    /**
     * Records a load picked outside the playlist. With the track identity in hand the
     * playlist adopts it right away (swapping the active entry or becoming a one-track
     * playlist). Without it, an inactive saved playlist is dropped now and the entry is
     * created by [adoptLoadedTrackIntoPlaylist] once the identity resolves.
     */
    private fun beginOutsideSelection(track: PlaylistTrack? = null) {
        if (track != null) {
            adoptLoadedTrackIntoPlaylist(track)
            return
        }
        if (state.value.playlist.isInactiveSavedPlaylist()) {
            clearPlaylistState()
        }
    }

    private fun showSourceJobFailure(error: String?, errorCode: String?, sourceProvider: String) {
        playbackCoordinator.setAnalysisError(
            ErrorDisplay.describe(
                raw = error,
                errorCode = errorCode,
                sourceProvider = sourceProvider,
                fallback = ErrorDisplay.LOADING_FAILED
            )
        )
    }

    private fun adoptSourceEntryJob(
        sourceId: String,
        jobId: String,
        title: String?,
        artist: String?,
        tuningParams: String?
    ) {
        val jobEntry = migrateLegacyServerTrackId(sourceId, jobId, title, artist, tuningParams)
        playWithJobEntrySettings(jobEntry)
        adoptLoadedTrackIntoPlaylist(
            playlistTrackForServerTrack(jobId, title, artist, jobEntry.loadTuning(tuningParams), jobEntry?.playMode)
        )
    }

    // A failed job is not written into the playlist or favorites.
    private fun migrateUnlessFailed(
        lookup: TrackAnalysisResult?,
        sourceId: String,
        jobId: String,
        title: String?,
        artist: String?,
        tuningParams: String?
    ): PlaylistTrack? =
        if (lookup?.status == "failed") null else migrateLegacyServerTrackId(sourceId, jobId, title, artist, tuningParams)

    private fun PlaylistTrack?.loadTuning(fallback: String?): String? = if (this != null) tuningParams else fallback

    // Renames source-id entries and favorites to the job id; returns the entry that already held the job.
    private fun migrateLegacyServerTrackId(
        legacyTrackId: String,
        jobId: String,
        title: String?,
        artist: String?,
        tuningParams: String?
    ): PlaylistTrack? {
        val legacyCanonical = canonicalTrackId(legacyTrackId) ?: return null
        val canonicalJobTrackId = canonicalJobId(jobId) ?: return null
        if (legacyCanonical == canonicalJobTrackId) return null
        val jobEntry = state.value.playlist.serverEntryFor(canonicalJobTrackId)

        val favorites = state.value.favorites
        val updatedFavorites = favorites.map { favorite ->
            if (canonicalTrackId(favorite.uniqueSongId) == legacyCanonical) {
                favorite.copy(uniqueSongId = canonicalJobTrackId)
            } else {
                favorite
            }
        }
        if (updatedFavorites != favorites) {
            favoritesController.updateFavorites(updatedFavorites)
        }

        updatePlaylistState {
            it.withServerTrackIdMigrated(legacyCanonical, canonicalJobTrackId, title, artist, tuningParams)
        }
        return jobEntry
    }

    // A load of a job that already has a playlist entry plays with that entry's settings.
    private fun playWithJobEntrySettings(jobEntry: PlaylistTrack?) {
        if (jobEntry == null) return
        playbackCoordinator.setPendingTuningParams(jobEntry.tuningParams)
        setPlaybackMode(jobEntry.playMode.toPlaybackMode())
    }

    fun setPlayAfterLoaded(checked: Boolean) {
        updatePlaybackState { it.copy(playAfterLoaded = checked) }
        // Checked after the load ended, while its screen plays out.
        maybeStartPlayAfterLoaded()
    }

    fun setLoadingShown(shown: Boolean) {
        updatePlaybackState { if (it.loadingShown == shown) it else it.copy(loadingShown = shown) }
    }

    private fun maybeStartPlayAfterLoaded() {
        if (!shouldStartPlayAfterLoaded(state.value.playback)) {
            return
        }
        updatePlaybackState { it.copy(playAfterLoaded = false) }
        togglePlayback()
    }

    private fun handleStableTrackLoaded() {
        adoptLoadedTrackIntoPlaylist(currentPlaylistTrackOrNull())
        maybeStartPlayAfterLoaded()
    }

    private fun playlistTrackForServerTrack(
        trackId: String,
        title: String?,
        artist: String?,
        tuningParams: String?,
        playMode: FavoritePlayMode? = null
    ): PlaylistTrack? {
        return serverPlaylistTrack(trackId, title, artist, tuningParams, playMode)
    }

    private fun playlistTrackForLocalCached(localId: String): PlaylistTrack? {
        val normalized = localId.trim()
        if (normalized.isBlank()) return null
        val cached = state.value.localCachedTracks.firstOrNull { it.localId == normalized } ?: return null
        return PlaylistTrack(
            id = normalized,
            type = PlaylistTrackType.LocalCached,
            title = cached.title,
            artist = cached.artist
        )
    }

    private fun currentPlaylistTrackOrNull(): PlaylistTrack? {
        val currentState = state.value
        val playback = currentState.playback
        val identity = loadedPlaylistTrackIdentityOrNull(currentState) ?: return null
        val isServerTrack = identity.type == PlaylistTrackType.Server
        return PlaylistTrack(
            id = identity.id,
            type = identity.type,
            title = playback.trackTitle,
            artist = playback.trackArtist,
            tuningParams = if (isServerTrack) {
                capturedTuningParams(currentState)
            } else {
                null
            },
            playMode = if (isServerTrack) {
                playback.playMode.toFavoritePlayModeOrNull()
            } else {
                null
            }
        )
    }

    private fun capturedTuningParams(
        state: UiState,
        savedParams: String? = currentPlaylistServerTrackTuningParams(state)
    ): String? {
        return tuningParamsForCurrentTrack(state, savedParams, playbackCoordinator::buildTuningParamsString)
    }

    /**
     * Writes tuning and play mode edited after load onto the active playlist entry, so
     * reopening a saved playlist replays what the track last sounded like rather than the
     * settings it carried when it was added.
     *
     * Local-cached entries are skipped: their tuning lives in the per-track file that
     * [LocalAnalysisService] writes and reads back on open.
     */
    private fun captureActivePlaylistTrackSettings(tuningParams: String?) {
        val currentState = state.value
        if (!currentState.playlist.isActive()) return
        val identity = loadedPlaylistTrackIdentityOrNull(currentState) ?: return
        if (identity.type != PlaylistTrackType.Server) return
        updatePlaylistState {
            it.withCurrentTrackSettings(
                trackId = identity.id,
                type = identity.type,
                tuningParams = tuningParams,
                playMode = currentState.playback.playMode.toFavoritePlayModeOrNull()
            )
        }
    }

    // Shows why an add is refused and returns true, or returns false.
    private fun showPlaylistAddRefusal(track: PlaylistTrack? = null): Boolean {
        val message = when (playlistAddRefusal(state.value.playlist, currentPlaylistTrackOrNull(), track)) {
            PlaylistAddRefusal.LoadTrackFirst -> R.string.playlist_load_track_first
            PlaylistAddRefusal.AlreadyAdded -> R.string.playlist_already_added
            PlaylistAddRefusal.Full -> R.string.playlist_full
            null -> return false
        }
        viewModelScope.launch { showToast(UiText.Res(message)) }
        return true
    }

    // playlist_add fires only from the successful-insert branches: duplicate, cap, and
    // no-loaded-track rejections deliberately log nothing (matching web), so hammering a
    // full playlist can't inflate the counts. A null analyticsSource logs nothing —
    // on-device library adds stay unlogged, like their select_track counterpart.
    private fun addTrackToPlaylistFromLongPress(track: PlaylistTrack, analyticsSource: String?): Boolean {
        if (showPlaylistAddRefusal(track)) return false
        val current = currentPlaylistTrackOrNull()
        if (!state.value.playlist.isInitialized() && current != null) {
            updatePlaylistState { initializePlaylist(current, track) }
        } else {
            updatePlaylistState { it.appendTrack(track) }
        }
        logPlaylistAdd(analyticsSource, track)
        syncPlaybackServiceSession()
        viewModelScope.launch { showToast(UiText.Res(R.string.playlist_added)) }
        return true
    }

    private fun logPlaylistAdd(source: String?, track: PlaylistTrack) {
        if (source == null) return
        analytics.logPlaylistAdd(source, track.id, state.value.playlist.tracks.size)
    }

    // Every resolved load lands in the playlist: as the active entry's replacement (named in a
    // toast), or as a one-track playlist so the next launch can offer to continue it.
    private fun adoptLoadedTrackIntoPlaylist(track: PlaylistTrack?) {
        if (track == null) return
        val replaced = state.value.playlist.replacedTrackOrNull(
            track,
            state.value.playback.reusableTrackIdsForMatching()
        )
        updatePlaylistState { it.adoptOutsideTrack(track) }
        if (replaced != null) {
            val title = replaced.title ?: UiText.Res(R.string.common_untitled)
            viewModelScope.launch { showToast(UiText.Res(R.string.playlist_replaced, title)) }
        }
    }

    private fun loadPlaylistTrack(
        track: PlaylistTrack,
        playAfterLoaded: Boolean = false
    ) {
        when (track.type) {
            PlaylistTrackType.Server -> {
                // Honor the track's saved play mode as the playlist advances; a null
                // playMode (untagged/jukebox favorites, top songs) falls back to jukebox.
                // Not selectPlaybackMode: this switch belongs to the incoming track, and
                // the outgoing entry is still the one playing.
                setPlaybackMode(track.playMode.toPlaybackMode())
                loadTrackByIdInternal(
                    track.id,
                    track.title,
                    track.artist,
                    track.tuningParams,
                    playAfterLoaded
                )
            }
            PlaylistTrackType.LocalCached -> localAnalysisCoordinator.openCachedLocalTrack(
                localId = track.id,
                playAfterLoaded = playAfterLoaded
            )
        }
    }

    fun toggleFavoriteForCurrent(): FavoriteToggleResult {
        val currentState = state.value
        val playback = currentState.playback
        val currentTrackId = playback.shareTrackIdOrNull() ?: return FavoriteToggleResult.NoTrack
        val currentCanonicalId =
            canonicalJobId(currentTrackId) ?: return FavoriteToggleResult.NoTrack
        if (shouldBlockListenFavoriteToggle(currentState)) {
            return FavoriteToggleResult.BlockedInFlight
        }
        val favorites = currentState.favorites
        val syncFromListenToggle = hasRealFavoritesSyncPath(currentState)
        val currentTrackIds = playback.reusableTrackIdsForMatching()
        val existing = favorites.firstOrNull {
            canonicalTrackId(it.uniqueSongId) in currentTrackIds
        }
        return if (existing != null) {
            // Tapping a drifted star saves what the track sounds like now rather than dropping the
            // favorite: removing it is how the stored tuning is discarded, and that stays available
            // once the marker clears, or from the favorites list.
            if (hasFavoriteTuningDrift(currentState, existing)) {
                // The stored id is kept: a favorite held under a legacy source id stays under it,
                // so the sync reconciles this as an edit rather than a remove and an add.
                val capturedTuning = capturedTuningParams(currentState, existing.tuningParams)
                val capturedPlayMode = playback.playMode.toFavoritePlayModeOrNull()
                favoritesController.updateFavorites(
                    // Every entry the track matches, the way the removal below clears every one of
                    // them: a track can match both a legacy source id and its job id, and leaving
                    // the second behind would keep stale tuning under an id still in use.
                    favorites.map { favorite ->
                        if (canonicalTrackId(favorite.uniqueSongId) in currentTrackIds) {
                            favorite.copy(
                                tuningParams = capturedTuning,
                                playMode = capturedPlayMode
                            )
                        } else {
                            favorite
                        }
                    },
                    fromListenToggle = syncFromListenToggle
                )
                return FavoriteToggleResult.Updated
            }
            favoritesController.updateFavorites(
                favorites.filterNot {
                    canonicalTrackId(it.uniqueSongId) in currentTrackIds
                },
                fromListenToggle = syncFromListenToggle
            )
            FavoriteToggleResult.Removed
        } else {
            if (favorites.size >= sanitizeMaxFavorites(currentState.maxFavorites)) {
                FavoriteToggleResult.LimitReached
            } else {
                // Blank stays blank in the stored favorite; the list shows its own fallback.
                val title = playback.trackTitle?.takeIf { it.isNotBlank() }.orEmpty()
                val artist = playback.trackArtist?.takeIf { it.isNotBlank() } ?: ""
                val newFavorite = FavoriteTrack(
                    uniqueSongId = currentCanonicalId,
                    title = title,
                    artist = artist,
                    duration = playback.trackDurationSeconds,
                    sourceType = if (playback.lastYouTubeId.isNullOrBlank()) null else FavoriteSourceType.Youtube,
                    tuningParams = capturedTuningParams(currentState),
                    playMode = playback.playMode.toFavoritePlayModeOrNull()
                )
                favoritesController.updateFavorites(
                    favorites + newFavorite,
                    fromListenToggle = syncFromListenToggle
                )
                analytics.logFavorite(currentCanonicalId, title)
                FavoriteToggleResult.Added
            }
        }
    }

    // Web parity: a user-supplied track (upload or URL submission) is silently favorited once
    // its analysis is applied. One-shot — any applied analysis resolves the pending id, so a
    // stale pending can't fire when the same job is later reloaded via search. No analytics
    // event and no toast, matching web's auto path.
    private fun maybeAutoFavoriteUserSupplied(response: TrackAnalysisResult) {
        val pending = pendingAutoFavoriteJobId ?: return
        pendingAutoFavoriteJobId = null
        val favorite = autoFavoriteForUserSuppliedTrack(
            state = state.value,
            responseJobId = canonicalJobId(response.id),
            pendingJobId = pending,
            sourceProvider = response.sourceProvider,
            sourceId = response.sourceId,
            engineTuningParams = playbackCoordinator::buildTuningParamsString
        ) ?: return
        favoritesController.updateFavorites(state.value.favorites + favorite)
    }

    fun removeFavorite(uniqueSongId: String) {
        val remaining = favoritesWithoutTrack(state.value.favorites, uniqueSongId) ?: return
        favoritesController.updateFavorites(remaining)
    }

    // The API reports this job gone for good, so a favorite under its id can never load.
    private suspend fun removeFavoriteForMissingJob(jobId: String) {
        val remaining = favoritesWithoutTrack(state.value.favorites, jobId) ?: return
        favoritesController.updateFavorites(remaining)
        showToast(UiText.Res(R.string.common_favorites_removed))
    }

    fun refreshTopSongs() {
        whenServerReachable(searchCoordinator::refreshTopSongs)
    }

    fun refreshRecentSongs() {
        whenServerReachable(searchCoordinator::refreshRecentSongs)
    }

    fun refreshTrendingSongs() {
        whenServerReachable(searchCoordinator::refreshTrendingSongs)
    }

    // Foreground only: the host collects this while started.
    suspend fun probeWhileServerDown() =
        serverGateway.reachability.probeWhileServerDown(SERVER_DOWN_PROBE_INTERVAL_MS) { probeThen {} }

    // Probes the current server, then runs then with the result in state; with no server or no network, at once.
    private fun probeThen(then: () -> Unit): Job? {
        val current = state.value
        val canProbe = current.appMode == AppMode.Server && current.baseUrl.isNotBlank() && hasNetwork
        if (!canProbe) {
            then()
            return null
        }
        return viewModelScope.launch {
            // A probe can gate a track load with the screen off, where the CPU sleeps without a hold.
            audioLoadWakeLock.hold { sharedProbe(current.baseUrl) }
            // The offline collector runs later; then reads the probe result from state.
            _state.update { it.copy(offline = serverGateway.reachability.state.value.offline) }
            then()
        }
    }

    // One probe in flight per server; a caller that arrives during it waits for the same result.
    private suspend fun sharedProbe(baseUrl: String) {
        val inFlight = probeInFlight?.takeIf { (url, probe) -> url == baseUrl && probe.isActive }?.second
        val probe = inFlight
            ?: viewModelScope.async { serverGateway.probe(baseUrl) }.also { probeInFlight = baseUrl to it }
        probe.await()
    }

    // Offline with a network is a guess that can be stale, so a skip past an entry asks the server first.
    private fun afterSkipReachabilityCheck(forward: Boolean, fromTrackEnd: Boolean, decide: () -> Unit) {
        val current = state.value
        if (!shouldProbeBeforePlaylistSkip(current, serverGateway.reachability.state.value, forward)) return decide()
        // One skip waits at a time; a track end replaces a waiting press, which its own check would drop.
        if (skipProbe?.isActive == true && !fromTrackEnd) return
        skipProbe?.cancel()
        // The session shows the ended track while the probe runs.
        if (fromTrackEnd) syncPlaybackServiceSession()
        val origin = playlistSkipOrigin(current)
        skipProbe = probeThen { if (shouldSkipAfterProbe(origin, state.value)) decide() }
    }

    // Offline, a request waits for one probe, so it runs only when the server answers.
    private fun whenServerReachable(refresh: () -> Unit): Job? {
        if (!state.value.offline) {
            refresh()
            return null
        }
        fun modeAndServer() = state.value.appMode to normalizedBaseUrlForComparison(state.value.baseUrl)
        val origin = modeAndServer()
        return probeThen {
            if (!state.value.offline && modeAndServer() == origin) refresh()
        }
    }

    // The latest search request replaces one that still waits for its probe.
    private fun searchWhenServerReachable(request: () -> Unit) {
        gatedSearch?.cancel()
        gatedSearch = whenServerReachable(request)
    }

    fun runSpotifySearch(query: String) {
        query.trim().takeIf { it.isNotEmpty() }?.let(analytics::logSearch)
        // Set at submit, so a search that waits for its probe does not replace text typed in that time.
        setSearchQuery(query)
        searchWhenServerReachable { searchCoordinator.runSpotifySearch(query) }
    }

    fun selectServerPlaylistTrack(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playMode: FavoritePlayMode? = null
    ) {
        if (blockPlaybackChangeWhileLoading()) return
        analytics.logSelectTrack(analyticsSelectSource(state.value.topSongsTab), trackId, title)
        selectServerTrackInternal(trackId, title, artist, tuningParams, playMode)
    }

    private fun selectServerTrackInternal(
        trackId: String,
        title: String?,
        artist: String?,
        tuningParams: String?,
        playMode: FavoritePlayMode?
    ) {
        val track = playlistTrackForServerTrack(trackId, title, artist, tuningParams, playMode)
        beginOutsideSelection(track)
        loadTrackById(
            track?.id ?: trackId,
            track?.title ?: title,
            track?.artist ?: artist,
            track?.tuningParams ?: tuningParams
        )
    }

    fun selectFavoriteTrack(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playMode: FavoritePlayMode? = null
    ) {
        if (blockPlaybackChangeWhileLoading()) return
        analytics.logSelectTrack("favorites", trackId, title)
        // Restore the play mode the track was favorited in before loading so the
        // track opens in jukebox or autocanonizer accordingly. Legacy favorites
        // (null playMode) fall back to jukebox. Not selectPlaybackMode: the outgoing
        // track is still loaded and still the active playlist entry, which would take
        // the incoming favorite's mode as its own.
        setPlaybackMode(playMode.toPlaybackMode())
        selectServerTrackInternal(trackId, title, artist, tuningParams, playMode)
    }

    fun addServerTrackToPlaylist(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null
    ) {
        val track = playlistTrackForServerTrack(trackId, title, artist, tuningParams) ?: return
        addTrackToPlaylistFromLongPress(track, analyticsSelectSource(state.value.topSongsTab))
    }

    fun addFavoriteTrackToPlaylist(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playMode: FavoritePlayMode? = null
    ) {
        // Carry the favorite's play mode into the playlist entry so playback honors
        // it when this track is reached during advancement (see loadPlaylistTrack).
        val track = playlistTrackForServerTrack(trackId, title, artist, tuningParams, playMode) ?: return
        addTrackToPlaylistFromLongPress(track, "favorites")
    }

    fun selectLocalCachedPlaylistTrack(localId: String) {
        if (blockPlaybackChangeWhileLoading()) return
        val track = playlistTrackForLocalCached(localId) ?: return
        beginOutsideSelection(track)
        openCachedLocalTrack(track.id)
    }

    fun addLocalCachedTrackToPlaylist(localId: String) {
        val track = playlistTrackForLocalCached(localId) ?: return
        addTrackToPlaylistFromLongPress(track, analyticsSource = null)
    }

    fun selectSpotifyTrack(item: RemoteMusicSearchItem) {
        if (blockPlaybackChangeWhileLoading()) return
        beginOutsideSelection()
        val baseUrl = state.value.baseUrl
        if (baseUrl.isBlank()) return
        val name = item.name.orEmpty()
        val artist = item.artist ?: ""
        val duration = item.duration ?: return
        if (showTrackLengthLimitIfExceeded(duration)) {
            return
        }
        // Spotify picks have no YouTube id yet, so track_id is omitted (matches web).
        analytics.logSelectTrack("search", null, analyticsSearchResultTitle(name, artist))
        remoteTrackLoadCoordinator.launch {
            // The lookup needs both fields (the server rejects a blank one).
            if (name.isNotBlank() && artist.isNotBlank()) {
                try {
                    val response = serverGateway.getJobByTrack(baseUrl, name, artist)
                    if (shouldReuseLookupJob(response)) {
                        val jobId = canonicalJobId(response!!.id) ?: return@launch
                        val trackId = jobId
                        if (state.value.playback.isCasting) {
                            clearSearchSelectionState()
                            adoptLoadedTrackIntoPlaylist(
                                playlistTrackForServerTrack(trackId, name, artist, null)
                            )
                            castPlaybackCoordinator.castTrackId(
                                jobId = jobId,
                                title = name,
                                artist = artist,
                                youtubeId = parseTrackId(trackId)?.youtubeId
                            )
                            applyActiveTab(TabId.Play, recordHistory = true)
                            return@launch
                        }
                        adoptLoadedTrackIntoPlaylist(
                            playlistTrackForServerTrack(trackId, name, artist, null)
                        )
                        loadExistingJob(
                            jobId,
                            trackId,
                            response,
                            name,
                            artist
                        )
                        return@launch
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: HttpStatusException) {
                    if (error.statusCode == 422) {
                        showServerTrackLengthLimitError()
                        return@launch
                    }
                    AppLog.warn(TAG, "Job lookup by track failed", error)
                    // Fall back to YouTube matches.
                } catch (error: IOException) {
                    AppLog.warn(TAG, "Job lookup by track failed", error)
                    // Fall back to YouTube matches.
                } catch (error: IllegalArgumentException) {
                    AppLog.warn(TAG, "Job lookup by track failed", error)
                    // Fall back to YouTube matches.
                } catch (error: IllegalStateException) {
                    AppLog.warn(TAG, "Job lookup by track failed", error)
                    // Fall back to YouTube matches.
                }
            }
            fetchYoutubeMatches(name, artist, duration)
        }
    }

    fun addSpotifyTrackToPlaylist(item: RemoteMusicSearchItem) {
        if (showTrackLengthLimitIfExceeded(item.duration)) return
        when (val plan = searchResultAddPlan(item)) {
            is SearchResultAddPlan.Add -> addTrackToPlaylistFromLongPress(plan.track, "search")
            is SearchResultAddPlan.ShowMatches -> {
                // The matches replace the results, so an add that would be refused stops here.
                if (!showPlaylistAddRefusal()) {
                    fetchYoutubeMatches(plan.name, plan.artist, plan.duration)
                }
            }
            null -> Unit
        }
    }

    // Stores the video id with the Spotify title and artist; the job is created when it is played.
    fun addYoutubeTrackToPlaylist(item: RemoteVideoSearchItem) {
        if (showTrackLengthLimitIfExceeded(item.duration)) return
        val track = searchVideoPlaylistTrack(item, state.value.search) ?: return
        if (addTrackToPlaylistFromLongPress(track, "search")) {
            clearSearchSelectionState()
        }
    }

    fun selectYoutubeTrack(item: RemoteVideoSearchItem) {
        if (blockPlaybackChangeWhileLoading()) return
        beginOutsideSelection()
        val selection = resolveRemoteVideoSelection(item, state.value.search) ?: return
        val duration = item.duration
        if (showTrackLengthLimitIfExceeded(duration)) {
            return
        }
        analytics.logSelectTrack(
            "search",
            selection.youtubeId,
            analyticsSearchResultTitle(selection.title, selection.artist)
        )
        startYoutubeAnalysis(selection.youtubeId, selection.title, selection.artist)
    }

    fun fetchYoutubeMatches(name: String, artist: String, duration: Double) =
        searchWhenServerReachable { searchCoordinator.fetchYoutubeMatches(name, artist, duration) }

    fun startYoutubeAnalysis(youtubeId: String, title: String? = null, artist: String? = null) {
        if (blockPlaybackChangeWhileLoading()) return
        beginOutsideSelection()
        val baseUrl = state.value.baseUrl
        if (baseUrl.isBlank()) return
        val resolvedTitle = title.takeIfNotBlank()
            ?: state.value.search.pendingTrackName.takeIfNotBlank()
        val resolvedArtist = artist.takeIfNotBlank()
            ?: state.value.search.pendingTrackArtist.takeIfNotBlank()
        val trackId = youtubeId.trim()
        if (trackId.isBlank()) return
        if (loadCachedSourceByJobId(trackId, resolvedTitle, resolvedArtist, null) != null) {
            clearSearchSelectionState()
            return
        }
        if (state.value.playback.isCasting) {
            clearSearchSelectionState()
            applyActiveTab(TabId.Play, recordHistory = true)
            launchCastSelection {
                val knownJobId = resolveKnownJobIdForSource(
                    state = state.value,
                    sourceProvider = SOURCE_PROVIDER_YOUTUBE,
                    sourceId = youtubeId
                )
                if (!knownJobId.isNullOrBlank()) {
                    castPlaybackCoordinator.castTrackId(
                        jobId = knownJobId,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        youtubeId = trackId
                    )
                    return@launchCastSelection
                }
                try {
                    val existing = serverGateway.getJobBySource(baseUrl, SOURCE_PROVIDER_YOUTUBE, youtubeId)
                    val resolvedJobId = canonicalJobId(existing?.id)
                    if (!resolvedJobId.isNullOrBlank()) {
                        val jobEntry = migrateLegacyServerTrackId(
                            trackId,
                            resolvedJobId,
                            resolvedTitle,
                            resolvedArtist,
                            null
                        )
                        castPlaybackCoordinator.castTrackId(
                            jobId = resolvedJobId,
                            title = resolvedTitle,
                            artist = resolvedArtist,
                            youtubeId = trackId,
                            tuningParams = jobEntry?.tuningParams
                        )
                        return@launchCastSelection
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: HttpStatusException) {
                    if (error.statusCode == 422) {
                        showServerTrackLengthLimitError()
                        return@launchCastSelection
                    }
                } catch (_: IOException) {
                } catch (_: IllegalArgumentException) {
                } catch (_: IllegalStateException) {
                }
                val resolvedJobId = queueYoutubeAnalysisForCast(
                    youtubeId = youtubeId,
                    title = resolvedTitle,
                    artist = resolvedArtist
                )
                if (resolvedJobId == null) {
                    return@launchCastSelection
                }
                val jobEntry = migrateLegacyServerTrackId(trackId, resolvedJobId, resolvedTitle, resolvedArtist, null)
                castPlaybackCoordinator.castTrackId(
                    jobId = resolvedJobId,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    youtubeId = trackId,
                    tuningParams = jobEntry?.tuningParams
                )
            }
            return
        }
        prepareServerTrackLoad(
            tuningParams = null
        ) { current ->
            current.copy(
                search = resetSearchStateAfterTrackSelection(current.search),
                playback = current.playback.copy(
                    audioLoading = false,
                    lastYouTubeId = trackId,
                    trackTitle = resolvedTitle,
                    trackArtist = resolvedArtist
                )
            )
        }
        launchServerTrackLoadWithCache(
            cachedJobId = null,
            failureLogMessage = "Failed to start YouTube analysis"
        ) {
            val existing = serverGateway.getJobBySource(baseUrl, SOURCE_PROVIDER_YOUTUBE, trackId)
            if (existing != null) {
                val jobId = canonicalJobId(existing.id)
                    ?: return@launchServerTrackLoadWithCache false
                adoptSourceEntryJob(trackId, jobId, resolvedTitle, resolvedArtist, null)
                return@launchServerTrackLoadWithCache remoteTrackLoadCoordinator.loadOrPoll(
                    existing,
                    fallbackJobId = jobId
                )
            }
            val response = serverGateway.startVideoAnalysis(
                baseUrl,
                trackId,
                resolvedTitle,
                resolvedArtist
            )
            if (response.status == "failed") {
                showSourceJobFailure(response.error, response.errorCode, response.sourceProvider ?: SOURCE_PROVIDER_YOUTUBE)
                return@launchServerTrackLoadWithCache true
            }
            val responseId = canonicalJobId(response.id) ?: return@launchServerTrackLoadWithCache false
            adoptSourceEntryJob(trackId, responseId, resolvedTitle, resolvedArtist, null)
            playbackCoordinator.setAnalysisQueued(response.progress?.roundToInt(), response.message?.let(UiText::Raw))
            playbackCoordinator.setJobLoadingStep(response.status, response.progress, response.message)
            playbackCoordinator.setLastJobId(responseId)
            playbackCoordinator.startPoll(responseId)
            true
        }
    }

    fun submitTrackUrl(rawUrl: String) = submitTrackUrl(rawUrl, UserSourceEntryPoint.Ui)

    private fun submitTrackUrl(rawUrl: String, entryPoint: UserSourceEntryPoint) {
        if (blockPlaybackChangeWhileLoading()) return
        val baseUrl = state.value.baseUrl
        if (baseUrl.isBlank()) return
        if (
            !allowsUserSource(
                allowed = state.value.allowUserUrl,
                entryPoint = entryPoint,
                deniedMessage = SHARE_URL_NOT_ALLOWED_MESSAGE
            )
        ) {
            return
        }
        val normalized = normalizeSupportedSourceUrl(rawUrl)
        if (normalized == null) {
            updateSearchState {
                it.copy(urlErrorMessage = UiText.Res(R.string.error_enter_supported_link))
            }
            return
        }
        beginOutsideSelection()
        analytics.logUpload("url")
        normalized.youtubeId?.let { loadCachedSourceByJobId(it, null, null, null) }?.let { jobId ->
            updateSearchState(::resetSearchStateAfterTrackSelection)
            pendingAutoFavoriteJobId = jobId
            return
        }
        if (state.value.playback.isCasting) {
            updateSearchState(::resetSearchStateAfterTrackSelection)
            applyActiveTab(TabId.Play, recordHistory = true)
            launchCastSelection {
                val jobId = queueUrlAnalysisForCast(normalized) ?: return@launchCastSelection
                castPlaybackCoordinator.castTrackId(
                    jobId = jobId,
                    youtubeId = normalized.youtubeId
                )
            }
            return
        }
        prepareServerTrackLoad(tuningParams = null) { current ->
            current.copy(
                search = resetSearchStateAfterTrackSelection(current.search),
                playback = current.playback.copy(
                    audioLoading = false,
                    lastYouTubeId = normalized.youtubeId
                )
            )
        }
        launchServerTrackLoadWithCache(
            cachedJobId = null,
            failureLogMessage = "Failed to start URL analysis"
        ) {
            // Known-video fast path: skips the slow server-side source resolution when the job
            // already exists. Lookup failures fall through to the URL endpoint, which dedupes too.
            if (normalized.youtubeId != null) {
                val existing = try {
                    serverGateway.getJobBySource(baseUrl, SOURCE_PROVIDER_YOUTUBE, normalized.youtubeId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: IOException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                } catch (_: IllegalStateException) {
                    null
                }
                val existingJobId = canonicalJobId(existing?.id)
                if (existing != null && existingJobId != null) {
                    pendingAutoFavoriteJobId = existingJobId
                    return@launchServerTrackLoadWithCache remoteTrackLoadCoordinator.loadOrPoll(
                        existing,
                        fallbackJobId = existingJobId
                    )
                }
            }
            val response = try {
                serverGateway.startUrlAnalysis(baseUrl, normalized.url, null, null)
            } catch (error: HttpStatusException) {
                val failure = urlAnalysisHttpFailure(
                    statusCode = error.statusCode,
                    responseBody = error.responseBody,
                    sourceProvider = normalized.provider
                ) ?: throw error
                playbackCoordinator.setAnalysisError(failure)
                return@launchServerTrackLoadWithCache true
            }
            pendingAutoFavoriteJobId = canonicalJobId(response.id)
            remoteTrackLoadCoordinator.loadOrPoll(response)
        }
    }

    fun uploadTrackFile(uri: Uri) = uploadTrackFile(uri, UserSourceEntryPoint.Ui)

    private fun uploadTrackFile(uri: Uri, entryPoint: UserSourceEntryPoint) {
        if (blockPlaybackChangeWhileLoading()) return
        val baseUrl = state.value.baseUrl
        if (baseUrl.isBlank()) return
        val appMode = state.value.appMode
        if (
            !allowsUserSource(
                allowed = state.value.allowUserUpload,
                entryPoint = entryPoint,
                deniedMessage = SHARE_UPLOAD_NOT_ALLOWED_MESSAGE
            )
        ) {
            return
        }
        // Resolving a content URI reaches the providing app, which for a cloud-backed document can
        // mean fetching the file, so none of it may run on the caller's thread.
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val mimeType = withContext(Dispatchers.IO) {
                runCatching { resolver.getType(uri) }.getOrNull()
            }
            val resolvedDisplayName = withContext(Dispatchers.IO) { queryDisplayName(uri) }
            val fileName =
                resolveUploadFileName(resolvedDisplayName, mimeType, state.value.allowedUploadExts)
            if (fileName == null) {
                showToast(unsupportedUploadTypeMessage(state.value.allowedUploadExts))
                return@launch
            }
            val sizeBytes = withContext(Dispatchers.IO) { queryContentSize(uri) }
            val maxUploadSize = state.value.maxUploadSizeBytes
            if (maxUploadSize != null && sizeBytes != null && sizeBytes > maxUploadSize) {
                showToast(
                    UiText.Res(R.string.upload_too_large, formatUploadSizeLimitMb(maxUploadSize))
                )
                return@launch
            }
            // Local duration probe saves a doomed upload; the server's 422 remains the authority.
            val durationSeconds = withContext(Dispatchers.IO) { probeContentDurationSeconds(uri) }
            if (showTrackLengthLimitIfExceeded(durationSeconds)) {
                return@launch
            }
            // The metadata hops above yield the main thread, so re-check what a load started
            // meanwhile before committing to this one.
            if (blockPlaybackChangeWhileLoading()) return@launch
            // The file was chosen for the server that was selected when the picker returned, and
            // the size was measured against that server's limits. Pointing the app elsewhere
            // mid-hop makes both stale, so the upload is dropped rather than sent to a server the
            // user has moved away from.
            if (state.value.baseUrl != baseUrl || state.value.appMode != appMode) return@launch
            startUploadTrackLoad(baseUrl, uri, fileName, sizeBytes, mimeType)
        }
    }

    private fun startUploadTrackLoad(
        baseUrl: String,
        uri: Uri,
        fileName: String,
        sizeBytes: Long?,
        mimeType: String?
    ) {
        beginOutsideSelection()
        analytics.logUpload("file")
        val title = uploadTitleFromFileName(fileName)
        if (state.value.playback.isCasting) {
            applyActiveTab(TabId.Play, recordHistory = true)
            launchCastSelection {
                val jobId = queueUploadForCast(uri, fileName, sizeBytes, mimeType)
                    ?: return@launchCastSelection
                castPlaybackCoordinator.castTrackId(jobId = jobId, title = title)
            }
            return
        }
        prepareServerTrackLoad(tuningParams = null) { current ->
            current.copy(
                search = resetSearchStateAfterTrackSelection(current.search),
                playback = current.playback.copy(
                    audioLoading = false,
                    trackTitle = title
                )
            )
        }
        launchServerTrackLoadWithCache(
            cachedJobId = null,
            failureLogMessage = "Failed to upload track"
        ) {
            val response = try {
                uploadTrackToServer(baseUrl, uri, fileName, sizeBytes, mimeType)
            } catch (error: HttpStatusException) {
                val failure = uploadHttpFailure(error.statusCode, error.responseBody)
                    ?: throw error
                playbackCoordinator.setAnalysisError(failure)
                return@launchServerTrackLoadWithCache true
            }
            pendingAutoFavoriteJobId = canonicalJobId(response.id)
            remoteTrackLoadCoordinator.loadOrPoll(response)
        }
    }

    /**
     * Run the multipart upload with progress relayed into the loading UI. The progress callback
     * fires on OkHttp's IO thread and keeps firing if the surrounding coroutine is cancelled
     * mid-body (the blocking call can't be interrupted), so it re-checks the job before touching
     * state to keep a stale upload from stomping a newer track's loading screen. Loading state is
     * applied on the main thread because it also drives the foreground playback service.
     */
    private suspend fun uploadTrackToServer(
        baseUrl: String,
        uri: Uri,
        fileName: String,
        sizeBytes: Long?,
        mimeType: String?
    ): TrackAnalysisResult {
        val resolver = getApplication<Application>().contentResolver
        // Fail fast on an unreadable URI before any bytes hit the network.
        withContext(Dispatchers.IO) {
            openUploadStream(resolver, uri).close()
        }
        val requestJob = kotlin.coroutines.coroutineContext[Job]
        var lastPercent = -1
        val onBytesWritten: ((Long) -> Unit)? = if (sizeBytes != null && sizeBytes > 0) {
            { bytes ->
                val percent = ((bytes * 100) / sizeBytes).toInt().coerceIn(0, 100)
                if (percent != lastPercent && requestJob?.isActive != false) {
                    lastPercent = percent
                    viewModelScope.launch {
                        if (requestJob?.isActive != false) {
                            playbackCoordinator.setAnalysisProgress(percent, UiText.Res(R.string.upload_uploading))
                            playbackCoordinator.setLoadingStep(
                                LoadingStep(LoadingTask.ServerAnalysis, LoadingStepId.Fetch, percent / 100f)
                            )
                        }
                    }
                }
            }
        } else {
            null
        }
        return serverGateway.uploadTrack(
            baseUrl = baseUrl,
            fileName = fileName,
            sizeBytes = sizeBytes ?: -1L,
            contentType = mimeType,
            onBytesWritten = onBytesWritten
        ) {
            openUploadStream(resolver, uri)
        }
    }

    /**
     * Open a content URI for upload. A grant can lapse between the URI being handed over and the
     * bytes being read, which surfaces as a [SecurityException] the transfer paths have no handler
     * for, so it reads as the unreadable-source failure it is. The relay reopens the stream on
     * retry, which puts a lapsed grant in the middle of a transfer as well as at its start.
     */
    private fun openUploadStream(resolver: ContentResolver, uri: Uri): InputStream =
        try {
            resolver.openInputStream(uri) ?: throw IOException("Unable to open $uri")
        } catch (error: SecurityException) {
            throw IOException("No longer permitted to read $uri", error)
        }

    /**
     * Queue a track on the server for casting and return its job id, or null once the reason has
     * been surfaced as a toast. Every failure clears the loading state the request may have raised:
     * a cast has no loading screen to cancel from, so anything left in flight would lock out the
     * next track selection. [httpErrorMessage] maps a non-422 HTTP failure, falling back to the
     * generic message when it has nothing specific to say.
     */
    private suspend fun queueForCast(
        fallbackSourceProvider: String? = null,
        httpErrorMessage: (statusCode: Int, responseBody: String?) -> UiText? = { _, _ -> null },
        request: suspend (baseUrl: String) -> CastQueueResponse
    ): String? {
        val baseUrl = state.value.baseUrl.trim()
        val jobId = if (baseUrl.isBlank()) {
            showToast(CAST_QUEUE_FAILURE_MESSAGE)
            null
        } else {
            try {
                val response = request(baseUrl)
                if (response.status == "failed") {
                    showToast(
                        ErrorDisplay.format(
                            raw = response.error,
                            errorCode = response.errorCode,
                            sourceProvider = response.sourceProvider ?: fallbackSourceProvider,
                            fallback = CAST_QUEUE_FAILURE_MESSAGE
                        )
                    )
                    null
                } else {
                    canonicalJobId(response.id)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: HttpStatusException) {
                if (error.statusCode == 422) {
                    showServerTrackLengthLimitError()
                } else {
                    showToast(
                        httpErrorMessage(error.statusCode, error.responseBody)
                            ?: CAST_QUEUE_FAILURE_MESSAGE
                    )
                }
                null
            } catch (_: IOException) {
                showToast(CAST_QUEUE_FAILURE_MESSAGE)
                null
            } catch (_: IllegalArgumentException) {
                showToast(CAST_QUEUE_FAILURE_MESSAGE)
                null
            } catch (_: IllegalStateException) {
                showToast(CAST_QUEUE_FAILURE_MESSAGE)
                null
            }
        }
        if (jobId == null) {
            playbackCoordinator.clearAnalysisLoading()
        }
        return jobId
    }

    private suspend fun queueUrlAnalysisForCast(normalized: NormalizedSourceUrl): String? =
        queueForCast(
            fallbackSourceProvider = normalized.provider,
            httpErrorMessage = { statusCode, responseBody ->
                urlAnalysisHttpFailure(
                    statusCode = statusCode,
                    responseBody = responseBody,
                    sourceProvider = normalized.provider
                )?.message
            }
        ) { baseUrl ->
            serverGateway.startUrlAnalysis(baseUrl, normalized.url, null, null).toCastQueueResponse()
        }

    private suspend fun queueUploadForCast(
        uri: Uri,
        fileName: String,
        sizeBytes: Long?,
        mimeType: String?
    ): String? =
        queueForCast(
            httpErrorMessage = { statusCode, responseBody ->
                uploadHttpFailure(statusCode, responseBody)?.message
            }
        ) { baseUrl ->
            uploadTrackToServer(baseUrl, uri, fileName, sizeBytes, mimeType).toCastQueueResponse()
        }

    private fun probeContentDurationSeconds(uri: Uri): Double? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(getApplication(), uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let { it / 1000.0 }
        } finally {
            retriever.release()
        }
    }.getOrNull()

    fun clearUrlErrorMessage() {
        if (state.value.search.urlErrorMessage == null) return
        updateSearchState { it.copy(urlErrorMessage = null) }
    }

    fun loadTrackById(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playAfterLoaded: Boolean = false
    ) {
        if (blockPlaybackChangeWhileLoading()) return
        beginOutsideSelection()
        loadTrackByIdInternal(
            trackId,
            title,
            artist,
            tuningParams,
            playAfterLoaded = playAfterLoaded,
            ignoreLoadingLock = true
        )
    }

    // Listen links keep a multi-track playlist alive instead of replacing it, so a shared
    // link opened mid-session joins the playlist rather than wiping it.
    private fun loadTrackByIdFromListenLink(
        trackId: String,
        title: String?,
        artist: String?,
        tuningParams: String?
    ) {
        if (blockPlaybackChangeWhileLoading()) return
        loadTrackByJobIdInternal(trackId, title, artist, tuningParams, ignoreLoadingLock = true) {
            playlistTrackForServerTrack(trackId, title, artist, tuningParams)?.let { track ->
                updatePlaylistState { it.adoptPreservedTrack(track) }
            }
        }
    }

    private fun loadTrackByIdInternal(
        trackId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playAfterLoaded: Boolean = false,
        ignoreLoadingLock: Boolean = false
    ) {
        if (!ignoreLoadingLock && blockPlaybackChangeWhileLoading()) return
        val parsed = parseTrackId(trackId) ?: return
        when {
            parsed.youtubeId != null -> {
                if (ignoreLoadingLock) {
                    loadTrackBySource(
                        sourceProvider = SOURCE_PROVIDER_YOUTUBE,
                        sourceId = parsed.youtubeId,
                        title = title,
                        artist = artist,
                        tuningParams = tuningParams,
                        playAfterLoaded = playAfterLoaded,
                        ignoreLoadingLock = true
                    )
                } else {
                    loadTrackByYoutubeId(
                        youtubeId = parsed.youtubeId,
                        title = title,
                        artist = artist,
                        tuningParams = tuningParams,
                        playAfterLoaded = playAfterLoaded
                    )
                }
            }
            parsed.jobId != null -> {
                if (ignoreLoadingLock) {
                    loadTrackByJobIdInternal(
                        jobId = parsed.jobId,
                        title = title,
                        artist = artist,
                        tuningParams = tuningParams,
                        playAfterLoaded = playAfterLoaded,
                        ignoreLoadingLock = true
                    )
                } else {
                    loadTrackByJobId(
                        jobId = parsed.jobId,
                        title = title,
                        artist = artist,
                        tuningParams = tuningParams,
                        playAfterLoaded = playAfterLoaded
                    )
                }
            }
        }
    }

    fun loadTrackByYoutubeId(
        youtubeId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playAfterLoaded: Boolean = false
    ) {
        if (blockPlaybackChangeWhileLoading()) return
        beginOutsideSelection()
        loadTrackBySource(
            sourceProvider = SOURCE_PROVIDER_YOUTUBE,
            sourceId = youtubeId,
            title = title,
            artist = artist,
            tuningParams = tuningParams,
            playAfterLoaded = playAfterLoaded,
            ignoreLoadingLock = true
        )
    }

    private fun loadTrackBySource(
        sourceProvider: String,
        sourceId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playAfterLoaded: Boolean = false,
        ignoreLoadingLock: Boolean = false
    ) {
        if (!ignoreLoadingLock && blockPlaybackChangeWhileLoading()) return
        val baseUrl = state.value.baseUrl
        if (baseUrl.isBlank()) return
        val provider = sourceProviderFromRaw(sourceProvider) ?: return
        val normalizedSourceId = sourceId.trim()
        if (normalizedSourceId.isBlank()) return
        val youtubeId = if (provider == SOURCE_PROVIDER_YOUTUBE) normalizedSourceId else null
        val metadata = resolveTrackLoadMetadata(
            trackId = youtubeId ?: normalizedSourceId,
            title = title,
            artist = artist,
            search = state.value.search,
            favorites = state.value.favorites
        )
        val resolvedTitle = metadata.title
        val resolvedArtist = metadata.artist
        val cachedJobId =
            loadCachedSourceByJobId(normalizedSourceId, resolvedTitle, resolvedArtist, tuningParams, playAfterLoaded)
        if (cachedJobId != null) return
        if (state.value.playback.isCasting) {
            applyActiveTab(TabId.Play, recordHistory = true)
            launchCastSelection {
                val knownJobId = resolveKnownJobIdForSource(
                    state = state.value,
                    sourceProvider = provider,
                    sourceId = normalizedSourceId
                )
                if (!knownJobId.isNullOrBlank()) {
                    castPlaybackCoordinator.castTrackId(
                        jobId = knownJobId,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        youtubeId = youtubeId,
                        tuningParams = tuningParams
                    )
                    return@launchCastSelection
                }

                if (provider == SOURCE_PROVIDER_YOUTUBE) {
                    try {
                        val existing = serverGateway.getJobBySource(baseUrl, provider, normalizedSourceId)
                        val resolvedJobId = canonicalJobId(existing?.id)
                        if (!resolvedJobId.isNullOrBlank()) {
                            val jobEntry = migrateUnlessFailed(
                                existing,
                                normalizedSourceId,
                                resolvedJobId,
                                resolvedTitle,
                                resolvedArtist,
                                tuningParams
                            )
                            castPlaybackCoordinator.castTrackId(
                                jobId = resolvedJobId,
                                title = resolvedTitle,
                                artist = resolvedArtist,
                                youtubeId = youtubeId,
                                tuningParams = jobEntry.loadTuning(tuningParams)
                            )
                            return@launchCastSelection
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: HttpStatusException) {
                        if (error.statusCode == 422) {
                            showServerTrackLengthLimitError()
                            return@launchCastSelection
                        }
                    } catch (_: IOException) {
                    } catch (_: IllegalArgumentException) {
                    } catch (_: IllegalStateException) {
                    }
                    val resolvedJobId = queueYoutubeAnalysisForCast(
                        youtubeId = normalizedSourceId,
                        title = resolvedTitle,
                        artist = resolvedArtist
                    )
                    if (resolvedJobId == null) {
                        return@launchCastSelection
                    }
                    val jobEntry = migrateLegacyServerTrackId(
                        normalizedSourceId,
                        resolvedJobId,
                        resolvedTitle,
                        resolvedArtist,
                        tuningParams
                    )
                    castPlaybackCoordinator.castTrackId(
                        jobId = resolvedJobId,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        youtubeId = youtubeId,
                        tuningParams = jobEntry.loadTuning(tuningParams)
                    )
                    return@launchCastSelection
                }

                try {
                    val existing = serverGateway.getJobBySource(baseUrl, provider, normalizedSourceId)
                    val resolvedJobId = canonicalJobId(existing?.id)
                    if (resolvedJobId.isNullOrBlank()) {
                        showToast(CAST_QUEUE_FAILURE_MESSAGE)
                        return@launchCastSelection
                    }
                    val jobEntry = migrateUnlessFailed(
                        existing,
                        normalizedSourceId,
                        resolvedJobId,
                        resolvedTitle,
                        resolvedArtist,
                        tuningParams
                    )
                    castPlaybackCoordinator.castTrackId(
                        jobId = resolvedJobId,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        tuningParams = jobEntry.loadTuning(tuningParams)
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: HttpStatusException) {
                    if (error.statusCode == 422) {
                        showServerTrackLengthLimitError()
                        return@launchCastSelection
                    }
                    AppLog.error(TAG, "Failed to resolve source for cast", error)
                    showToast(CAST_QUEUE_FAILURE_MESSAGE)
                } catch (error: IOException) {
                    if (isOfflineNetworkFailure(error, hasNetwork)) {
                        AppLog.warn(TAG, "Failed to resolve source for cast", error)
                    } else {
                        AppLog.error(TAG, "Failed to resolve source for cast", error)
                    }
                    showToast(CAST_QUEUE_FAILURE_MESSAGE)
                } catch (error: IllegalArgumentException) {
                    AppLog.error(TAG, "Failed to resolve source for cast", error)
                    showToast(CAST_QUEUE_FAILURE_MESSAGE)
                } catch (error: IllegalStateException) {
                    AppLog.error(TAG, "Failed to resolve source for cast", error)
                    showToast(CAST_QUEUE_FAILURE_MESSAGE)
                }
            }
            return
        }
        prepareServerTrackLoad(tuningParams = tuningParams) { current ->
            current.copy(
                playback = current.playback.copy(
                    audioLoading = false,
                    lastYouTubeId = youtubeId,
                    trackTitle = resolvedTitle,
                    trackArtist = resolvedArtist,
                    playAfterLoaded = playAfterLoaded
                )
            )
        }
        launchServerTrackLoadWithCache(
            cachedJobId = null,
            failureLogMessage = "Failed to load track by source"
        ) {
            val existing = serverGateway.getJobBySource(baseUrl, provider, normalizedSourceId)
            // A failed job is not written into the playlist; a retry looks the source up again.
            if (existing?.status == "failed") {
                // Only a YouTube source can be retried by its id; other sources retry by the job.
                if (provider != SOURCE_PROVIDER_YOUTUBE) {
                    return@launchServerTrackLoadWithCache remoteTrackLoadCoordinator.loadOrPoll(existing)
                }
                showSourceJobFailure(existing.error, existing.errorCode, existing.sourceProvider ?: provider)
                return@launchServerTrackLoadWithCache true
            }
            if (existing != null) {
                val jobId = canonicalJobId(existing.id)
                    ?: return@launchServerTrackLoadWithCache false
                adoptSourceEntryJob(normalizedSourceId, jobId, resolvedTitle, resolvedArtist, tuningParams)
                return@launchServerTrackLoadWithCache remoteTrackLoadCoordinator.loadOrPoll(
                    existing,
                    fallbackJobId = jobId
                )
            }
            if (provider != SOURCE_PROVIDER_YOUTUBE) {
                return@launchServerTrackLoadWithCache false
            }
            val started = serverGateway.startVideoAnalysis(
                baseUrl = baseUrl,
                videoId = normalizedSourceId,
                title = resolvedTitle,
                artist = resolvedArtist
            )
            if (started.status == "failed") {
                showSourceJobFailure(started.error, started.errorCode, started.sourceProvider ?: provider)
                return@launchServerTrackLoadWithCache true
            }
            val responseId = canonicalJobId(started.id) ?: return@launchServerTrackLoadWithCache false
            adoptSourceEntryJob(normalizedSourceId, responseId, resolvedTitle, resolvedArtist, tuningParams)
            playbackCoordinator.setAnalysisQueued(started.progress?.roundToInt(), started.message?.let(UiText::Raw))
            playbackCoordinator.setJobLoadingStep(started.status, started.progress, started.message)
            playbackCoordinator.setLastJobId(responseId)
            playbackCoordinator.startPoll(responseId)
            true
        }
    }

    // A source id with a cached job loads by that job id, so a legacy id needs no server lookup.
    private fun loadCachedSourceByJobId(
        sourceId: String,
        title: String?,
        artist: String?,
        tuningParams: String?,
        playAfterLoaded: Boolean = false
    ): String? {
        // A cast receiver loads from the server, so the cast paths keep their own lookup.
        if (state.value.playback.isCasting) return null
        val jobId = playbackCoordinator.serverTrackCacheIndex.snapshot.value.jobIdFor(sourceId) ?: return null
        val jobEntry = migrateLegacyServerTrackId(sourceId, jobId, title, artist, tuningParams)
        playWithJobEntrySettings(jobEntry)
        val loadTuning = jobEntry.loadTuning(tuningParams)
        loadTrackByJobIdInternal(jobId, title, artist, loadTuning, playAfterLoaded, ignoreLoadingLock = true)
        return jobId
    }

    fun loadTrackByJobId(
        jobId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playAfterLoaded: Boolean = false
    ) {
        if (blockPlaybackChangeWhileLoading()) return
        loadTrackByJobIdInternal(
            jobId = jobId,
            title = title,
            artist = artist,
            tuningParams = tuningParams,
            playAfterLoaded = playAfterLoaded,
            ignoreLoadingLock = true
        )
    }

    private fun loadTrackByJobIdInternal(
        jobId: String,
        title: String? = null,
        artist: String? = null,
        tuningParams: String? = null,
        playAfterLoaded: Boolean = false,
        ignoreLoadingLock: Boolean = false,
        // Runs before the track loads, once the job is known to exist and has not failed.
        onJobFound: () -> Unit = {}
    ) {
        if (!ignoreLoadingLock && blockPlaybackChangeWhileLoading()) return
        val baseUrl = state.value.baseUrl
        if (baseUrl.isBlank()) return
        val normalizedJobId = canonicalJobId(jobId) ?: return
        val metadata = resolveTrackLoadMetadata(
            trackId = normalizedJobId,
            title = title,
            artist = artist,
            search = state.value.search,
            favorites = state.value.favorites
        )
        val resolvedTitle = metadata.title
        val resolvedArtist = metadata.artist
        if (state.value.playback.isCasting) {
            onJobFound()
            castPlaybackCoordinator.castTrackId(
                jobId = normalizedJobId,
                title = resolvedTitle,
                artist = resolvedArtist,
                tuningParams = tuningParams
            )
            applyActiveTab(TabId.Play, recordHistory = true)
            return
        }
        val cached = playbackCoordinator.serverTrackCacheIndex.snapshot.value.isCached(normalizedJobId)
        if (cached) onJobFound()
        prepareServerTrackLoad(tuningParams = tuningParams) { current ->
            current.copy(
                playback = current.playback.copy(
                    audioLoading = false,
                    lastYouTubeId = null,
                    lastJobId = normalizedJobId,
                    trackTitle = resolvedTitle,
                    trackArtist = resolvedArtist,
                    playAfterLoaded = playAfterLoaded
                )
            )
        }
        launchServerTrackLoadWithCache(
            cachedJobId = normalizedJobId,
            failureLogMessage = "Failed to load track by job id",
            notFoundIsExpected = true
        ) {
            val response = loadRemoteExplicitJobInitialResponse(
                fetchJob = {
                    serverGateway.getAnalysis(baseUrl, normalizedJobId)
                },
                retryJob = {
                    serverGateway.retryJob(baseUrl, normalizedJobId)
                }
            )
            if (!cached && response.status != "failed") onJobFound()
            remoteTrackLoadCoordinator.loadOrPoll(response, fallbackJobId = normalizedJobId)
        }
    }

    private suspend fun loadExistingJob(
        jobId: String,
        trackId: String,
        response: TrackAnalysisResult,
        title: String? = null,
        artist: String? = null
    ) {
        val canonicalJobTrackId = canonicalJobId(jobId) ?: return
        val youtubeId = parseTrackId(trackId)?.youtubeId
        if (blockPlaybackChangeWhileLoading(showToast = false)) return
        if (state.value.playback.isCasting) {
            castPlaybackCoordinator.castTrackId(
                jobId = canonicalJobTrackId,
                title = title,
                artist = artist,
                youtubeId = youtubeId
            )
            applyActiveTab(TabId.Play, recordHistory = true)
            return
        }
        playbackCoordinator.resetForNewTrack(stopPlaybackService = false)
        _state.update {
            it.copy(
                search = resetSearchStateAfterTrackSelection(it.search),
                playback = it.playback.copy(
                    lastJobId = canonicalJobTrackId,
                    lastYouTubeId = youtubeId,
                    trackTitle = title,
                    trackArtist = artist
                )
            )
        }
        applyActiveTab(TabId.Play, recordHistory = true)
        playbackCoordinator.setAnalysisQueued(null, response.message?.let(UiText::Raw))
        try {
            val handled = remoteTrackLoadCoordinator.loadOrPoll(
                response,
                fallbackJobId = canonicalJobTrackId
            )
            if (handled) {
                return
            }
            playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IOException) {
            AppLog.warn(TAG, "Failed to load existing job", error)
            val offline = isOfflineNetworkFailure(error, hasNetwork)
            playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED, expected = offline)
        } catch (error: IllegalArgumentException) {
            AppLog.warn(TAG, "Failed to load existing job", error)
            playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
        } catch (error: IllegalStateException) {
            AppLog.warn(TAG, "Failed to load existing job", error)
            playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
        }
    }

    private fun prepareServerTrackLoad(
        tuningParams: String?,
        stateUpdate: (UiState) -> UiState
    ) {
        pendingAutoFavoriteJobId = null
        remoteTrackLoadCoordinator.cancel()
        playbackCoordinator.resetForNewTrack(stopPlaybackService = false)
        playbackCoordinator.setPendingTuningParams(tuningParams)
        _state.update(stateUpdate)
        applyActiveTab(TabId.Play, recordHistory = true)
    }

    private fun launchServerTrackLoadWithCache(
        cachedJobId: String?,
        failureLogMessage: String,
        notFoundIsExpected: Boolean = false,
        request: suspend () -> Boolean
    ) {
        remoteTrackLoadCoordinator.launch {
            playbackCoordinator.logLoadPowerState("Server track load start")
            if (cachedJobId != null && playbackCoordinator.tryLoadCachedTrack(cachedJobId)) {
                return@launch
            }
            diagnostics.logAnalysisStarted("server")
            playbackCoordinator.setAnalysisQueued(null, UiText.Res(R.string.status_fetching_audio))
            var attempt = 1
            while (true) {
                try {
                    val handled = request()
                    if (handled) {
                        diagnostics.logAnalysisCompleted("server")
                    } else {
                        diagnostics.logAnalysisFailed("server", "unhandled")
                        playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
                    }
                    return@launch
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: HttpStatusException) {
                    if (error.statusCode == 422) {
                        diagnostics.logAnalysisFailed("server", "track_length_limit")
                        showServerTrackLengthLimitError()
                    } else {
                        // Only a request that names a job treats 404 as a missing job. On
                        // the requests that start work, a 404 is a missing endpoint and
                        // stays a reported failure. The distinct reason keeps missing jobs
                        // countable once they no longer reach crash reporting.
                        val missingJob = notFoundIsExpected && error.isNotFound()
                        diagnostics.logAnalysisFailed(
                            "server",
                            if (missingJob) "not_found" else error.javaClass.simpleName
                        )
                        AppLog.warn(TAG, failureLogMessage, error)
                        playbackCoordinator.setAnalysisError(
                            ErrorDisplay.LOADING_FAILED,
                            cause = error,
                            expected = missingJob
                        )
                        if (missingJob && error.isJobNotFound() && cachedJobId != null) {
                            removeFavoriteForMissingJob(cachedJobId)
                        }
                    }
                    return@launch
                } catch (error: IOException) {
                    // Doze, standby and network handoff gate DNS/connect and MediaCodec transiently, so back off and
                    // retry the cached copy first; with no network the backoff cannot help. Doze keeps hasNetwork true.
                    val maxAttempts = if (hasNetwork) SERVER_LOAD_NETWORK_MAX_ATTEMPTS else 1
                    if (isRetryableNetworkError(error) && attempt < maxAttempts) {
                        AppLog.warn(TAG, "$failureLogMessage (attempt $attempt); retrying", error)
                        delay(SERVER_LOAD_NETWORK_BASE_RETRY_DELAY_MS shl (attempt - 1))
                        attempt += 1
                        if (cachedJobId != null && playbackCoordinator.tryLoadCachedTrack(cachedJobId)) {
                            diagnostics.logAnalysisCompleted("server")
                            return@launch
                        }
                        playbackCoordinator.setAnalysisQueued(null, UiText.Res(R.string.status_fetching_audio))
                        continue
                    }
                    val surface = resolveServerLoadFailureSurface(
                        error = error,
                        cachedJobId = cachedJobId,
                        cachedDecodeFailure = cachedJobId?.let {
                            playbackCoordinator.recentTransientDecodeFailure(it)
                        },
                        hasNetwork = hasNetwork
                    )
                    diagnostics.logAnalysisFailed("server", surface.reason)
                    if (!isRetryableNetworkError(error)) {
                        AppLog.warn(TAG, failureLogMessage, error)
                    }
                    playbackCoordinator.setAnalysisError(
                        surface.message,
                        cause = surface.cause,
                        expected = surface.expected
                    )
                    return@launch
                } catch (error: IllegalArgumentException) {
                    diagnostics.logAnalysisFailed("server", error.javaClass.simpleName)
                    AppLog.warn(TAG, failureLogMessage, error)
                    playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED, cause = error)
                    return@launch
                } catch (error: IllegalStateException) {
                    diagnostics.logAnalysisFailed("server", error.javaClass.simpleName)
                    AppLog.warn(TAG, failureLogMessage, error)
                    playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED, cause = error)
                    return@launch
                }
            }
        }
    }

    private suspend fun ensureJukeboxRuntimeReady(current: PlaybackState): Boolean {
        if (!current.audioLoaded || !controller.player.hasAudio()) {
            if (!playbackCoordinator.ensureAudioReady()) return false
        }
        val hasAnalysis = controller.engine.getGraphState() != null
        if (hasAnalysis) {
            return true
        }
        val trackId = current.shareTrackIdOrNull()
        if (!trackId.isNullOrBlank()) {
            playbackCoordinator.setAnalysisQueued(null, UiText.Res(R.string.status_restoring_track))
            loadTrackByIdInternal(
                trackId = trackId,
                title = current.trackTitle,
                artist = current.trackArtist,
                ignoreLoadingLock = true
            )
            return false
        }
        playbackCoordinator.setAnalysisError(UiText.Res(R.string.error_analysis_unavailable))
        return false
    }

    // Refires only when the mode or track changes, never on pause/resume,
    // matching the web app's play-event dedup.
    private var lastLoggedPlayKey: String? = null

    private fun logPlayStarted() {
        val playback = state.value.playback
        val trackId = playback.analyticsPlayTrackId()
        if (trackId == null) {
            // A track with no analytics id is now playing. Clear the dedup key so a later
            // replay of a previously-logged track is not mistaken for a resume.
            lastLoggedPlayKey = null
            return
        }
        val mode = analyticsPlayMode(playback.playMode)
        val key = "$mode:$trackId"
        if (lastLoggedPlayKey == key) return
        lastLoggedPlayKey = key
        analytics.logPlay(mode, trackId, analyticsPlayTrackTitle(trackId, playback.trackTitle))
    }

    fun togglePlayback() {
        val current = state.value.playback
        if (blockPlaybackChangeWhileLoading(showToast = false)) return
        if (
            shouldRetryFailedLoadFromTransport(state.value) &&
            transportRetryPressAction(current) == TransportRetryPressAction.RetryLoad
        ) {
            retryFailedLoad()
            return
        }
        if (current.isCasting) {
            toggleCastPlayback(current)
            return
        }
        if (!current.analysisLoaded) return
        if (current.playMode == PlaybackMode.Autocanonizer) {
            toggleAutocanonizerPlayback(current)
            return
        }
        if (current.playMode == PlaybackMode.WubMachine) {
            toggleWubMachinePlayback(current)
            return
        }
        if (current.isRunning) {
            pauseJukeboxPlayback()
            return
        }
        if (current.isPreparingSwing()) {
            viewModelScope.launch { showToast(UiText.Res(R.string.toast_playback_preparing_swing)) }
            return
        }
        startOrResumeJukeboxPlayback(current)
    }

    private fun pauseForSwingRender() {
        if (state.value.playback.isRunning) {
            pauseJukeboxPlayback()
        } else {
            // Also withdraws a play request parked on a delayed audio focus grant.
            controller.pausePlayback()
        }
    }

    private fun handleSwingReady(resumePlayback: Boolean) {
        val playback = state.value.playback
        if (playback.isRunning || playback.isPaused) {
            engine.syncToPlaybackPosition()
        }
        if (resumePlayback && !playback.isRunning) {
            startOrResumeJukeboxPlayback(playback)
        } else {
            maybeStartPlayAfterLoaded()
        }
    }

    private fun handleSwingFailed() {
        viewModelScope.launch { showToast(UiText.Res(R.string.toast_playback_swing_failed)) }
        resetAudioModeDefaults()
    }

    private fun pauseForWubMachineRender() {
        if (state.value.playback.isRunning) {
            pauseWubMachinePlayback()
        } else {
            controller.pausePlayback()
        }
    }

    private fun handleWubMachineReady(resumePlayback: Boolean) {
        val playback = state.value.playback
        if (resumePlayback && !playback.isRunning) {
            startOrResumeWubMachinePlayback(playback)
        } else {
            maybeStartPlayAfterLoaded()
        }
    }

    private fun handleWubMachineFailed() {
        viewModelScope.launch { showToast(WUB_MACHINE_FAILED_MESSAGE) }
        syncPlaybackServiceSession()
    }

    private fun toggleWubMachinePlayback(current: PlaybackState) {
        if (current.isRunning) {
            pauseWubMachinePlayback()
            return
        }
        if (current.wubRenderFailed) {
            wubMachineCoordinator.retry()
            wubMachineCoordinator.playWhenReady()
            return
        }
        if (current.isPreparingWubMachine()) {
            val toast = if (current.wubLoadingSamples) {
                R.string.toast_loading_samples
            } else {
                R.string.toast_playback_preparing_wub_machine
            }
            viewModelScope.launch { showToast(UiText.Res(toast)) }
            wubMachineCoordinator.playWhenReady()
            return
        }
        startOrResumeWubMachinePlayback(current)
    }

    private fun pauseWubMachinePlayback() {
        controller.wubMachine.pause()
        controller.pauseExternalPlayback()
        playbackCoordinator.stopListenTimer()
        playbackCoordinator.updateListenTimeDisplay()
        _state.update {
            it.copy(
                playback = it.playback.copy(isRunning = false, isPaused = true)
            )
        }
        syncPlaybackServiceSession()
    }

    /** Starts the remix from [from] seconds, resumes a paused one, or renders it first. */
    private fun startOrResumeWubMachinePlayback(current: PlaybackState, from: Double? = null) {
        viewModelScope.launch {
            if (!current.audioLoaded || !controller.player.hasAudio()) {
                if (!playbackCoordinator.ensureAudioReady()) return@launch
            }
            // A remix evicted with its audio is rendered again and started once it is back.
            wubMachineCoordinator.revalidate()
            if (state.value.playback.isPreparingWubMachine()) {
                wubMachineCoordinator.playWhenReady()
                return@launch
            }
            if (!controller.wubMachine.isReady()) {
                handleJukeboxPlaybackFailure("Wub Machine remix unavailable", WUB_MACHINE_FAILED_MESSAGE)
                return@launch
            }
            val resume = current.isPaused && from == null
            startWithAudioFocus {
                val started = controller.wubMachine.play(from ?: if (resume) null else 0.0)
                if (!started) {
                    handleJukeboxPlaybackFailure(
                        reason = controller.wubMachine.player.describeLastStartFailure()
                            ?: "Wub Machine player did not start"
                    )
                    return@startWithAudioFocus
                }
                controller.startExternalPlayback(resetTimers = !resume)
                playbackCoordinator.updateListenTimeDisplay()
                _state.update {
                    it.copy(
                        playback = it.playback.copy(isRunning = true, isPaused = false)
                    )
                }
                logPlayStarted()
                playbackCoordinator.clearAnalysisErrorForPlaybackStart()
                playbackCoordinator.startListenTimer()
                syncPlaybackServiceSession()
            }
        }
    }

    // Every mode's in-app start: at once on a focus grant, later on a delayed grant, or never when focus is refused.
    private fun startWithAudioFocus(start: () -> Unit) {
        when (controller.requestAudioFocusForStart(start)) {
            FocusStartResult.Granted -> start()
            FocusStartResult.Waiting -> syncPlaybackServiceSession()
            FocusStartResult.Denied -> reportAudioFocusDenied()
        }
    }

    // Another app or the system holds audio: the track stays as it is and the next press asks again.
    private fun reportAudioFocusDenied() {
        syncPlaybackServiceSession()
        viewModelScope.launch { showToast(UiText.Res(R.string.toast_playback_start_unavailable)) }
    }

    /** A tap on the remix timeline plays from there. */
    fun selectWubMachinePosition(seconds: Double) {
        val current = state.value.playback
        if (current.playMode != PlaybackMode.WubMachine || current.isCasting) return
        if (blockPlaybackChangeWhileLoading()) return
        if (!current.wubReady) {
            togglePlayback()
            return
        }
        if (current.isRunning) {
            controller.wubMachine.play(seconds)
            _state.update {
                it.copy(
                    playback = it.playback.copy(
                        wubMachine = it.playback.wubMachine.copy(positionSeconds = seconds)
                    )
                )
            }
            return
        }
        startOrResumeWubMachinePlayback(current, from = seconds)
    }

    fun setWubMachineLoop(enabled: Boolean) {
        controller.wubMachine.setLoop(enabled)
        _state.update {
            it.copy(
                playback = it.playback.copy(
                    wubMachine = it.playback.wubMachine.copy(loop = enabled)
                )
            )
        }
        viewModelScope.launch {
            preferences.setWubMachineLoop(enabled)
        }
    }

    fun setSpectrumEnabled(enabled: Boolean) {
        _state.update { it.copy(playback = it.playback.copy(spectrumEnabled = enabled)) }
        viewModelScope.launch {
            preferences.setSpectrumEnabled(enabled)
        }
        if (state.value.playback.isCasting) {
            castPlaybackCoordinator.sendCastVizOptions(spectrum = enabled)
        }
    }

    private fun toggleCastPlayback(current: PlaybackState) {
        if (!state.value.castEnabled) {
            notifyCastUnavailable()
            return
        }
        if (current.lastJobId.isNullOrBlank()) {
            viewModelScope.launch { showToast(UiText.Res(R.string.toast_select_track_first)) }
            return
        }
        val command = if (current.isRunning) "pause" else "play"
        val sent = sendCastCommand(command)
        if (!sent) {
            viewModelScope.launch { showToast(UiText.Res(R.string.cast_connect_first)) }
            return
        }
        if (command == "play") {
            logPlayStarted()
        }
        _state.update {
            it.copy(
                playback = it.playback.copy(
                    isRunning = !current.isRunning,
                    isPaused = current.isRunning
                )
            )
        }
        syncCastNotification()
    }

    private fun startOrResumeJukeboxPlayback(current: PlaybackState) {
        viewModelScope.launch {
            if (!ensureJukeboxRuntimeReady(current)) {
                return@launch
            }
            // Re-decoded audio arrives without its swung copy; render it again
            // and start once it is back.
            swingCoordinator.revalidate()
            if (state.value.playback.isPreparingSwing()) {
                swingCoordinator.playWhenReady()
                return@launch
            }
            try {
                if (controller.getTrackTitle().isNullOrBlank() && !current.trackTitle.isNullOrBlank()) {
                    controller.setTrackMeta(current.trackTitle, current.trackArtist)
                }
                val wasPaused = current.isPaused
                if (!wasPaused) {
                    lastCowbellBeatsPlayed = -1
                }
                val result = controller.playOrResumePlaybackResult()
                val running = result == PlaybackStartResult.Started
                val paused = controller.isPaused()
                playbackCoordinator.updateListenTimeDisplay()
                _state.update {
                    it.copy(
                        playback = it.playback.copy(
                            beatsPlayed = if (wasPaused) it.playback.beatsPlayed else 0,
                            currentBeatIndex = if (wasPaused) it.playback.currentBeatIndex else -1,
                            beatVisits = engine.getBeatVisits(),
                            canonizerOtherIndex = null,
                            isRunning = running,
                            isPaused = paused
                        )
                    )
                }
                when {
                    running -> {
                        logPlayStarted()
                        playbackCoordinator.clearAnalysisErrorForPlaybackStart()
                        playbackCoordinator.startListenTimer()
                        syncPlaybackServiceSession()
                    }
                    result == PlaybackStartResult.FocusDenied -> reportAudioFocusDenied()
                    paused -> {
                        playbackCoordinator.stopListenTimer()
                        syncPlaybackServiceSession()
                    }
                    result == PlaybackStartResult.PreparingAudioMode -> {
                        swingCoordinator.playWhenReady()
                    }
                    result == PlaybackStartResult.WaitingForFocus -> {
                        // Playback auto-starts when the delayed focus grant arrives, and that
                        // start's state broadcast syncs isRunning — not a failure, so no error
                        // surface and no service teardown.
                        syncPlaybackServiceSession()
                    }
                    else -> handleJukeboxPlaybackFailure(
                        reason = result.toString(),
                        userMessage = if ((result as? PlaybackStartResult.StartFailed)
                                ?.outputDeviceUnavailable == true
                        ) {
                            OUTPUT_DEVICE_UNAVAILABLE_MESSAGE
                        } else {
                            null
                        }
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IllegalArgumentException) {
                AppLog.error(TAG, "Playback toggle failed", error)
                handleJukeboxPlaybackFailure(reason = "togglePlayback threw ${error::class.simpleName}")
            } catch (error: IllegalStateException) {
                AppLog.error(TAG, "Playback toggle failed", error)
                handleJukeboxPlaybackFailure(reason = "togglePlayback threw ${error::class.simpleName}")
            }
        }
    }

    private fun pauseJukeboxPlayback() {
        controller.pausePlayback()
        playbackCoordinator.stopListenTimer()
        playbackCoordinator.updateListenTimeDisplay()
        _state.update {
            it.copy(
                playback = it.playback.copy(
                    isRunning = false,
                    isPaused = true,
                    canonizerOtherIndex = null
                )
            )
        }
        syncPlaybackServiceSession()
    }

    private fun handleJukeboxPlaybackFailure(reason: String, userMessage: UiText? = null) {
        AppLog.error(TAG, "Jukebox playback failure surfaced to UI: $reason")
        playbackCoordinator.stopListenTimer()
        // No service teardown here: setAnalysisError syncs the playback service
        // session, which keeps a retryable failed notification up (or resolves to
        // Hidden and stops the service when there is nothing to retry).
        playbackCoordinator.setAnalysisError(userMessage ?: UiText.Res(R.string.error_playback_failed))
    }

    private fun toggleAutocanonizerPlayback(current: PlaybackState) {
        if (current.isRunning) {
            controller.autocanonizer.pause()
            controller.pauseExternalPlayback()
            playbackCoordinator.stopListenTimer()
            playbackCoordinator.updateListenTimeDisplay()
            _state.update {
                it.copy(
                    playback = playbackStateAfterAutocanonizerPause(it.playback)
                )
            }
            syncPlaybackServiceSession()
        } else if (current.isPaused) {
            resumeAutocanonizerPlayback()
        } else {
            startAutocanonizerPlayback(0)
        }
    }

    private fun resumeAutocanonizerPlayback() {
        val current = state.value.playback
        viewModelScope.launch {
            if (!ensureAutocanonizerReady(current)) {
                return@launch
            }
            startWithAudioFocus {
                if (controller.autocanonizer.resume()) {
                    controller.startExternalPlayback(resetTimers = false)
                } else {
                    val fallbackIndex = current.currentBeatIndex.takeIf { it >= 0 } ?: 0
                    if (!startAutocanonizerTransport(controller, index = fallbackIndex, resetTimers = false)) {
                        reportAutocanonizerNotReady()
                        return@startWithAudioFocus
                    }
                }
                playbackCoordinator.updateListenTimeDisplay()
                _state.update {
                    it.copy(
                        playback = it.playback.copy(
                            isRunning = true,
                            isPaused = false,
                            canonizerOtherIndex = controller.autocanonizer.getForcedOtherIndex(),
                            canonizerTileColorOverrides = controller.autocanonizer.getTileColorOverrides()
                        )
                    )
                }
                playbackCoordinator.startListenTimer()
                syncPlaybackServiceSession()
            }
        }
    }

    private fun startAutocanonizerPlayback(index: Int) {
        val current = state.value.playback
        viewModelScope.launch {
            if (!ensureAutocanonizerReady(current)) {
                return@launch
            }
            startWithAudioFocus {
                _state.update {
                    it.copy(
                        playback = playbackStateAfterAutocanonizerStart(it.playback)
                    )
                }
                if (!startAutocanonizerTransport(controller, index = index, resetTimers = true)) {
                    reportAutocanonizerNotReady()
                    return@startWithAudioFocus
                }
                playbackCoordinator.updateListenTimeDisplay()
                _state.update {
                    it.copy(
                        playback = it.playback.copy(
                            canonizerTileColorOverrides = controller.autocanonizer.getTileColorOverrides(),
                            isRunning = true,
                            isPaused = false
                        )
                    )
                }
                logPlayStarted()
                playbackCoordinator.startListenTimer()
                syncPlaybackServiceSession()
            }
        }
    }

    private fun reportAutocanonizerNotReady() {
        playbackCoordinator.setAnalysisError(UiText.Res(R.string.error_autocanonizer_not_ready))
    }

    private suspend fun ensureAutocanonizerReady(current: PlaybackState): Boolean {
        if (!current.audioLoaded || !controller.player.hasAudio()) {
            if (!playbackCoordinator.ensureAudioReady()) return false
        }
        if (!controller.autocanonizer.isReady()) {
            controller.syncAutocanonizerAudio()
        }
        if (!controller.autocanonizer.isReady()) {
            playbackCoordinator.setAnalysisError(UiText.Res(R.string.error_autocanonizer_not_ready))
            return false
        }
        return true
    }

    fun setCastingConnected(isConnected: Boolean, deviceName: String? = null) {
        // Mirrors handleCastingConnected's own already-casting guard against the same state,
        // so reconnects and session resumes report one cast_start per session. The play mode
        // is read before the coordinator forces autocanonizer sessions over to jukebox.
        val playback = state.value.playback
        if (isConnected && !playback.isCasting) {
            analytics.logCastStart(analyticsPlayMode(playback.playMode))
            diagnostics.logCastConnected(analyticsPlayMode(playback.playMode))
        }
        if (!isConnected && playback.isCasting) {
            diagnostics.logCastDisconnected()
        }
        castSessionCoordinator.setCastingConnected(isConnected, deviceName)
    }

    fun stopCasting() {
        cancelCastSelection()
        castSessionCoordinator.stopCasting()
    }

    fun requestCastStatus() {
        castSessionCoordinator.requestCastStatus()
    }

    private fun sendCastCommand(command: String): Boolean {
        return castPlaybackCoordinator.sendCastCommand(command)
    }

    /**
     * Run a cast track selection, guaranteeing the loading state it raises is released. Handing a
     * track to the receiver clears that state itself, so reaching the end of [block] means the
     * selection ended without a handover — a refused queue, or a receiver that went away before it
     * could be given the track. A cast has no loading screen to cancel from, so anything left
     * raised locks out every later track selection. A cancelled selection is left to its canceller,
     * which is either tearing the cast down or starting the selection that replaces this one.
     */
    private fun launchCastSelection(block: suspend () -> Unit) {
        cancelCastSelection()
        castSelectionJob = viewModelScope.launch {
            block()
            playbackCoordinator.clearAnalysisLoading()
        }
    }

    private fun cancelCastSelection() {
        castSelectionJob?.cancel()
        castSelectionJob = null
    }

    private suspend fun queueYoutubeAnalysisForCast(
        youtubeId: String,
        title: String?,
        artist: String?
    ): String? =
        queueForCast(fallbackSourceProvider = SOURCE_PROVIDER_YOUTUBE) { baseUrl ->
            serverGateway.startVideoAnalysis(
                baseUrl = baseUrl,
                videoId = youtubeId,
                title = title,
                artist = artist
            ).toCastQueueResponse()
        }

    private fun sendCastVisualizationIndex(index: Int) {
        castPlaybackCoordinator.sendCastVisualizationIndex(index)
    }

    private fun notifyCastUnavailable() {
        viewModelScope.launch {
            showToast(UiText.Res(R.string.common_casting_unavailable))
        }
    }

    /**
     * Resolve the upload bodies for a Local-mode cast. Probes the content URI (a persisted permission
     * can lapse on reinstall/move/grant-cap) and requires the cached analysis JSON to exist, throwing
     * [CastSourceUnavailableException] otherwise so the coordinator surfaces the "re-pick the file"
     * error. The audio streams from the content URI without buffering the whole file in memory.
     */
    private fun buildCastLocalUploadSource(
        sourceUri: String,
        cacheKey: String,
        onAudioProgress: (bytesSent: Long, totalBytes: Long?) -> Unit
    ): CastLocalUploadSource {
        val uri = sourceUri.toUri()
        val resolver = getApplication<Application>().contentResolver
        val sizeBytes = queryContentSize(uri)
        try {
            resolver.openInputStream(uri)?.close()
                ?: throw CastSourceUnavailableException("Unable to open $uri")
        } catch (error: SecurityException) {
            throw CastSourceUnavailableException(error.message ?: "Permission lost for $uri", error)
        } catch (error: FileNotFoundException) {
            throw CastSourceUnavailableException(error.message ?: "File not found for $uri", error)
        }
        val analysisFile = localAnalysisService.analysisCacheFile(cacheKey)
        if (!analysisFile.exists()) {
            throw CastSourceUnavailableException("Cached analysis missing for $cacheKey")
        }
        // The relay echoes the audio Content-Type to the receiver verbatim and requires audio/*, so
        // never send a missing or non-audio type.
        val contentType = (resolver.getType(uri)?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg")
            .toMediaTypeOrNull()
        val audioBody = CastRelayClient.streamingBody(
            contentType = contentType,
            sizeBytes = sizeBytes ?: -1L,
            onBytesWritten = { bytes -> onAudioProgress(bytes, sizeBytes) }
        ) {
            openUploadStream(resolver, uri)
        }
        val analysisBody = analysisFile.asRequestBody("application/json".toMediaTypeOrNull())
        return CastLocalUploadSource(sizeBytes, audioBody, analysisBody)
    }

    private fun queryContentSize(uri: Uri): Long? = runCatching {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    cursor.getLong(index)
                } else {
                    null
                }
            }
    }.getOrNull()

    /**
     * The provider's name for a content URI. The server validates uploads by filename suffix and
     * derives the track title from the stem, so a share that arrives without a name still gets one.
     */
    private fun queryDisplayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    cursor.getString(index)
                } else {
                    null
                }
            }
    }.getOrNull()

    fun retryFailedLoad() {
        if (blockPlaybackChangeWhileLoading()) return
        val baseUrl = state.value.baseUrl.trim()
        if (baseUrl.isBlank()) {
            viewModelScope.launch { showToast(UiText.Res(R.string.toast_set_base_url_first)) }
            return
        }
        val current = state.value
        val retryRequest = failedLoadRetryRequest(current.playback, playbackCoordinator.getPendingTuningParams()) {
            capturedTuningParams(current)
        }
        if (retryRequest == null) {
            viewModelScope.launch { showToast(UiText.Res(R.string.toast_nothing_to_retry)) }
            return
        }
        remoteTrackLoadCoordinator.cancel()
        // Keep the playback service alive across the reset: retries often arrive from
        // the notification with the app backgrounded, where a stopped foreground
        // service can only be restarted inside a brief OS exemption — the notification
        // would vanish on press. The load that follows rolls the same notification
        // into its loading state.
        playbackCoordinator.resetForNewTrack(stopPlaybackService = false)
        // The reset leaves the state loading, so the load skips the loading lock.
        beginOutsideSelection()
        loadTrackByIdInternal(
            trackId = retryRequest.trackId,
            title = retryRequest.title,
            artist = retryRequest.artist,
            tuningParams = retryRequest.tuningParams,
            playAfterLoaded = retryRequest.playAfterLoaded,
            ignoreLoadingLock = true
        )
    }

    suspend fun deleteCurrentJob(): Boolean {
        if (state.value.playback.deleteInFlight) {
            return false
        }
        val jobId = playbackCoordinator.getLastJobId() ?: return false
        val baseUrl = state.value.baseUrl
        val adminKey = state.value.adminKey
        val playback = state.value.playback
        val trackIdsForRemoval = favoriteRemovalTrackIdsForDeletion(
            playback = playback,
            fallbackJobId = jobId
        )
        if (baseUrl.isBlank()) {
            return false
        }
        updatePlaybackState { it.copy(deleteInFlight = true) }
        return try {
            serverGateway.deleteJob(baseUrl, jobId, adminKey)
            if (playback.isCasting) {
                sendCastCommand("reset")
            }
            if (trackIdsForRemoval.isNotEmpty()) {
                playbackCoordinator.clearCachedTrack(jobId)
                val favorites = state.value.favorites
                val updatedFavorites = removeFavoritesForTrackIds(favorites, trackIdsForRemoval)
                if (updatedFavorites.size != favorites.size) {
                    favoritesController.updateFavorites(updatedFavorites)
                }
            }
            playbackCoordinator.resetForNewTrack()
            if (!state.value.twoPane) _state.update {
                val nextTab = defaultTabForMode(it.appMode)
                it.copy(
                    activeTab = nextTab,
                    topSongsTab = TopSongsTab.TopSongs,
                    searchPanelTab = SearchPanelTab.Search
                )
            }
            tabHistory.removeLastOrNull()?.let { last ->
                if (last != TabId.Play) {
                    tabHistory.addLast(last)
                }
            }
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: HttpStatusException) {
            handleDeleteCurrentJobFailure(error, jobId, adminKey)
            false
        } catch (error: IOException) {
            handleDeleteCurrentJobFailure(error, jobId, adminKey)
            false
        } catch (error: IllegalArgumentException) {
            handleDeleteCurrentJobFailure(error, jobId, adminKey)
            false
        } catch (error: IllegalStateException) {
            handleDeleteCurrentJobFailure(error, jobId, adminKey)
            false
        } finally {
            updatePlaybackState { it.copy(deleteInFlight = false) }
        }
    }

    private fun handleDeleteCurrentJobFailure(
        error: Exception,
        jobId: String,
        adminKey: String
    ) {
        AppLog.warn(TAG, "Failed to delete current job", error)
        if (adminKey.isBlank()) {
            playbackCoordinator.markDeleteEligibilityFailed(jobId)
        }
    }

    /**
     * Reports [jobId] to the server and surfaces the outcome as a toast. Runs on the view model
     * scope so the request and its toast survive the dialog leaving composition; [onFinished]
     * fires once either way.
     */
    fun reportTrack(jobId: String, reason: TrackReportReason, onFinished: () -> Unit) {
        val baseUrl = state.value.baseUrl
        viewModelScope.launch {
            val reported = try {
                serverGateway.reportTrack(baseUrl, jobId, reason)
                true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: HttpStatusException) {
                AppLog.warn(TAG, "Failed to report track", error)
                false
            } catch (error: IOException) {
                AppLog.warn(TAG, "Failed to report track", error)
                false
            } catch (error: IllegalArgumentException) {
                AppLog.warn(TAG, "Failed to report track", error)
                false
            }
            onFinished()
            showToast(UiText.Res(if (reported) R.string.toast_report_reported else R.string.toast_report_failed))
        }
    }

    fun dismissTrackLengthLimitErrorDialog() {
        _state.update { it.copy(trackLengthLimitErrorMessage = null) }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        // Reached only from the dialog's Set button, so this is the confirmed selection.
        analytics.logSleepTimer(analyticsSleepTimerDuration(option))
        SleepTimer.set(getApplication(), option.durationMs)
    }

    private fun serverTrackLengthLimitMessage(maxTrackLengthMinutes: Double): UiText =
        UiText.Res(R.string.error_search_max_track_length, formatMinutes(maxTrackLengthMinutes))

    private fun showServerTrackLengthLimitError() {
        val maxTrackLengthMinutes = state.value.maxTrackLengthMinutes
        val message = if (maxTrackLengthMinutes != null && maxTrackLengthMinutes > 0) {
            serverTrackLengthLimitMessage(maxTrackLengthMinutes)
        } else {
            UiText.Res(R.string.error_track_too_long)
        }
        playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
        _state.update { it.copy(trackLengthLimitErrorMessage = message) }
    }

    // Server-owned track-length limit (max_track_length from app-config). The
    // Chromecast duration cap is NOT checked here: the cast relay rejects
    // over-cap tracks at ingest and the receiver reports the rejection back,
    // so the app never carries its own copy of that limit.
    private fun showTrackLengthLimitIfExceeded(durationSeconds: Double?): Boolean {
        if (
            durationSeconds == null ||
            durationSeconds.isNaN() ||
            durationSeconds.isInfinite() ||
            durationSeconds <= 0
        ) {
            return false
        }
        val maxTrackLengthMinutes = state.value.maxTrackLengthMinutes
        if (maxTrackLengthMinutes != null &&
            maxTrackLengthMinutes > 0 &&
            durationSeconds > maxTrackLengthMinutes * 60
        ) {
            _state.update {
                it.copy(
                    trackLengthLimitErrorMessage = serverTrackLengthLimitMessage(maxTrackLengthMinutes)
                )
            }
            return true
        }
        return false
    }

    fun prepareForExit() {
        appLifecycleCoordinator.prepareForExit()
    }

    /**
     * navigateMethod names the user gesture ("next"/"prev"/"pick") for the
     * playlist_navigate event; automatic end-of-track advancement passes none, so it never
     * logs. The event fires here — after the can-move and load-in-progress guards but
     * before the track loads — matching when the web app fires it, so both platforms count
     * failed loads the same way.
     */
    fun selectPlaylistTrack(
        index: Int,
        playAfterLoaded: Boolean = false,
        navigateMethod: String? = null
    ) {
        val playlist = state.value.playlist
        val loadFailed = currentLoadFailed(state.value.playback)
        if (!playlist.canSelectTrackAt(index, state.value::isPlaylistTrackAvailable, loadFailed)) return
        if (blockPlaybackChangeWhileLoading()) return
        navigateMethod?.let(analytics::logPlaylistNavigate)
        val track = playlist.tracks[index]
        diagnostics.logPlaylistTrackSelected(index, track.id, track.title)
        updatePlaylistState { it.selectTrackAt(index) }
        loadPlaylistTrack(
            track = track,
            playAfterLoaded = playAfterLoaded
        )
    }

    fun selectPlaylistDialogTrack(index: Int) {
        selectPlaylistTrack(
            index = index,
            playAfterLoaded = shouldEnablePlayAfterLoadedForPlaylistSkip(state.value),
            navigateMethod = "pick"
        )
    }

    fun skipToPreviousPlaylistTrack() = skipToPlaylistTrack(forward = false, navigateMethod = "prev")

    fun skipToNextPlaylistTrack() = skipToPlaylistTrack(forward = true, navigateMethod = "next")

    private fun skipToPlaylistTrack(forward: Boolean, navigateMethod: String) {
        afterSkipReachabilityCheck(forward, fromTrackEnd = false) {
            val current = state.value
            val isAvailable: (PlaylistTrack) -> Boolean = current::isPlaylistTrackAvailable
            val index = with(current.playlist) {
                if (forward) nextAvailableIndex(isAvailable) else previousAvailableIndex(isAvailable)
            }
            if (blockPlaybackChangeWhileLoading(showToast = false) || index == null) return@afterSkipReachabilityCheck
            selectPlaylistTrack(
                index = index,
                playAfterLoaded = shouldEnablePlayAfterLoadedForPlaylistSkip(current),
                navigateMethod = navigateMethod
            )
        }
    }

    private fun advancePlaylistAfterTrackEnd(endedMode: PlaybackMode) {
        afterSkipReachabilityCheck(forward = true, fromTrackEnd = true) {
            val index = playlistIndexAfterTrackEnd(state.value, endedMode)
            if (index == null) return@afterSkipReachabilityCheck syncPlaybackServiceSession()
            selectPlaylistTrack(index = index, playAfterLoaded = true)
        }
    }

    fun removePlaylistTrack(index: Int) {
        updatePlaylistState { it.removeTrackAt(index) }
        syncPlaybackServiceSession()
    }

    fun movePlaylistTrack(from: Int, to: Int) {
        updatePlaylistState { it.moveTrack(from, to) }
        syncPlaybackServiceSession()
    }

    // Clearing while a track plays keeps it as the sole entry so it can still be resumed;
    // clearing from the empty screen drops the saved playlist entirely.
    fun clearPlaylist() {
        if (state.value.playlist.isActive()) {
            updatePlaylistState { it.clearedKeepingCurrent() }
        } else {
            clearPlaylistState()
        }
        syncPlaybackServiceSession()
    }

    // Resumes the saved position directly; like the web shortcut this logs no
    // playlist_navigate event.
    fun continueListening() {
        val playlist = state.value.playlist
        if (playlist.resumeTrack() == null) return
        selectPlaylistTrack(
            index = playlist.resumeIndex,
            playAfterLoaded = shouldEnablePlayAfterLoadedForPlaylistSkip(state.value),
            navigateMethod = null
        )
    }

    fun selectBeat(index: Int) {
        if (state.value.playback.playMode == PlaybackMode.Autocanonizer) {
            startAutocanonizerPlayback(index)
            return
        }
        val data = state.value.playback.vizData
        val selection = seekOrStartJukeboxAtBeat(controller, index, data)
        when (selection.startResult) {
            PlaybackStartResult.FocusDenied -> reportAudioFocusDenied()
            PlaybackStartResult.WaitingForFocus -> syncPlaybackServiceSession()
            else -> Unit
        }
        if (!selection.success) return
        if (selection.startedPlayback) {
            logPlayStarted()
            playbackCoordinator.startListenTimer()
            playbackCoordinator.updateListenTimeDisplay()
            syncPlaybackServiceSession()
        }
        _state.update {
            it.copy(
                playback = it.playback.copy(
                    currentBeatIndex = index,
                    selectedEdgeId = null,
                    beatVisits = engine.getBeatVisits(),
                    isRunning = controller.isPlaying(),
                    isPaused = controller.isPaused(),
                    canonizerOtherIndex = null
                )
            )
        }
    }

    val branchActions = BranchActions(
        // A tap on the selected branch deselects it.
        onSelect = { id -> selectBranch(id.takeIf { it != state.value.playback.selectedEdgeId }) },
        onStep = { step -> selectBranch(state.value.playback.adjacentEdgeId(step)) },
        onDelete = ::deleteSelectedBranch
    )

    private fun selectBranch(edgeId: Int?) {
        _state.update { it.copy(playback = it.playback.copy(selectedEdgeId = edgeId)) }
    }

    private fun deleteSelectedBranch() {
        val edge = state.value.playback.selectedEdge() ?: return
        // Cleared first, so a second tap finds nothing to delete.
        selectBranch(null)
        viewModelScope.launch {
            if (!tuningCoordinator.deleteBranch(edge)) return@launch
            // Deleting the custom anchor's edge resets the anchor.
            val message = if (isCustomAnchorEdge(edge)) R.string.toast_anchor_reset else R.string.toast_branch_deleted
            showToast(UiText.Res(message))
        }
    }

    fun setFavoritesSort(sortKey: FavoriteSortKey, sortDirection: FavoriteSortDirection) {
        if (
            state.value.favoritesSortKey == sortKey &&
            state.value.favoritesSortDirection == sortDirection
        ) {
            return
        }
        _state.update {
            it.copy(favoritesSortKey = sortKey, favoritesSortDirection = sortDirection)
        }
        viewModelScope.launch {
            preferences.setFavoritesSort(sortKey.name, sortDirection.name)
        }
    }

    fun setLocalAnalysisSort(sortKey: FavoriteSortKey, sortDirection: FavoriteSortDirection) {
        if (
            state.value.localAnalysisSortKey == sortKey &&
            state.value.localAnalysisSortDirection == sortDirection
        ) {
            return
        }
        _state.update {
            it.copy(localAnalysisSortKey = sortKey, localAnalysisSortDirection = sortDirection)
        }
        viewModelScope.launch {
            preferences.setLocalAnalysisSort(sortKey.name, sortDirection.name)
        }
    }

    private fun <T> Flow<T>.savedOrCastMirrored(): Flow<T> =
        savedOrCastMirrored(state.map { it.playback.isCasting })

    fun setActiveVisualization(index: Int) {
        if (index !in 0 until visualizationCount) {
            return
        }
        // Only the picker's onClick handlers call this. The saved-preference collector and
        // cast status sync write activeVizIndex straight to state, so restores, initial
        // render, and rotation never log. Re-picking the active entry isn't a change.
        if (index != state.value.playback.activeVizIndex) {
            visualizationIds.getOrNull(index)?.let(analytics::logSelectViz)
        }
        _state.update { it.copy(playback = it.playback.copy(activeVizIndex = index)) }
        viewModelScope.launch {
            preferences.setActiveVizIndex(index)
        }
        if (state.value.playback.isCasting) {
            sendCastVisualizationIndex(index)
        }
    }

    fun openFullscreenVisualization() {
        _state.update(::stateAfterFullscreenVisualizationOpen)
    }

    fun closeFullscreenVisualization() {
        _state.update(::stateAfterFullscreenVisualizationClose)
    }

    /**
     * Mode switch driven by the user on the loaded track, which the active playlist entry
     * records. Callers that switch mode on the way into a *different* track use
     * [setPlaybackMode] instead, so the outgoing entry keeps its own mode.
     */
    fun selectPlaybackMode(mode: PlaybackMode) {
        if (state.value.playback.playMode == mode) return
        setPlaybackMode(mode)
        captureActivePlaylistTrackSettings(capturedTuningParams(state.value))
    }

    fun setPlaybackMode(mode: PlaybackMode) {
        val current = state.value.playback
        if (current.playMode == mode) {
            return
        }
        // The autocanonizer plays through the shared jukebox audio player, so the audio-mode
        // effect is silenced in the player while another mode owns playback and re-armed
        // from the retained selection on the way back. PlaybackState.jukeboxAudioMode holds
        // the user's jukebox setting throughout; the other modes ignore it.
        if (mode != PlaybackMode.Jukebox) {
            controller.setJukeboxAudioMode(JukeboxAudioMode.Off)
        } else if (current.jukeboxAudioMode != JukeboxAudioMode.Off) {
            controller.setJukeboxAudioMode(
                current.jukeboxAudioMode,
                current.jukeboxAudioModeIntensity
            )
        }
        if (!current.isCasting) {
            val transportPlan = stopTransportForModeChange(
                controller = controller,
                previousMode = current.playMode,
                targetMode = mode,
                isRunning = current.isRunning || current.isPaused,
                onStopped = {
                    playbackCoordinator.stopListenTimer()
                    playbackCoordinator.updateListenTimeDisplay()
                }
            )
            if (transportPlan.clearAutocanonizerAudio) {
                controller.autocanonizer.clearSyncedAudio()
            }
            // The state update below clears the visits; a later restore reads them from here.
            engine.resetStats()
        }
        lastCowbellBeatsPlayed = -1
        playbackCoordinator.applyPlaybackMode(mode)
        _state.update {
            it.copy(
                playback = playbackStateAfterModeChange(
                    playback = it.playback,
                    preserveTransportState = current.isCasting
                )
            )
        }
        if (current.isCasting) {
            syncCastNotification()
        } else {
            syncPlaybackServiceSession()
        }
    }

    fun setCanonizerFinishOutSong(enabled: Boolean) {
        controller.autocanonizer.setFinishOutSong(enabled)
        _state.update {
            it.copy(
                playback = it.playback.copy(
                    canonizerFinishOutSong = enabled
                )
            )
        }
        viewModelScope.launch {
            preferences.setCanonizerFinishOutSong(enabled)
        }
    }

    fun buildShareUrl(): String? {
        val url = listenLinkCoordinator.buildShareUrl() ?: return null
        // Web logs share on clipboard copy; the Android equivalent is handing
        // the link to the share sheet, which the sole caller does with this url.
        state.value.playback.shareTrackIdOrNull()?.let(analytics::logShare)
        return url
    }

    fun applyTuning(
        threshold: Int?,
        minProb: Double,
        maxProb: Double,
        ramp: Double,
        highlightAnchorBranch: Boolean,
        highlightUpcomingJump: Boolean,
        justBackwards: Boolean,
        minJumpDistancePercent: Int,
        removeSequentialBranches: Boolean,
        audioModeWireValue: String? = null,
        audioModeIntensity: Int? = null
    ) {
        viewModelScope.launch {
            val currentPlayback = state.value.playback
            val currentTuning = state.value.tuning
            val requestedAudioModeWireValue = audioModeWireValue
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: if (currentPlayback.isCasting) {
                    currentPlayback.castAudioModeWireValue
                } else {
                    currentPlayback.jukeboxAudioMode.wireValue
                }
            val requestedAudioMode = when (currentPlayback.playMode) {
                PlaybackMode.Jukebox -> JukeboxAudioMode.fromWireValue(requestedAudioModeWireValue)
                    ?: currentPlayback.jukeboxAudioMode
                PlaybackMode.Autocanonizer, PlaybackMode.WubMachine -> JukeboxAudioMode.Off
            }
            val requestedIntensity = if (requestedAudioMode.supportsIntensity) {
                AudioModeIntensity.clamp(
                    audioModeIntensity
                        ?: if (currentPlayback.isCasting) {
                            currentPlayback.castAudioModeIntensity
                        } else {
                            currentPlayback.jukeboxAudioModeIntensity
                        }
                )
            } else {
                AudioModeIntensity.DEFAULT
            }
            // While casting, the receiver owns the audio mode and the local engine sits idle,
            // so the comparison base is the cast state the receiver last reported. Matching
            // buildCastTuningUpdate's own change test keeps "we sent it" and "we logged it"
            // from ever disagreeing.
            val audioModeChanged = currentPlayback.playMode == PlaybackMode.Jukebox && (
                if (currentPlayback.isCasting) {
                    currentPlayback.castAudioModeWireValue.trim() !=
                        requestedAudioModeWireValue.trim()
                } else {
                    currentPlayback.jukeboxAudioMode != requestedAudioMode
                }
                )
            val currentAudioModeIntensity = if (currentPlayback.isCasting) {
                currentPlayback.castAudioModeIntensity
            } else {
                currentPlayback.jukeboxAudioModeIntensity
            }
            val audioSettingsChanged = audioModeChanged ||
                (
                    currentPlayback.playMode == PlaybackMode.Jukebox &&
                        requestedAudioMode.supportsIntensity &&
                        currentAudioModeIntensity != requestedIntensity
                    )
            if (audioSettingsChanged && !currentPlayback.isCasting) {
                lastCowbellBeatsPlayed = -1
                controller.setJukeboxAudioMode(requestedAudioMode, requestedIntensity)
            }
            // False after a track reset during the apply: nothing is logged or applied, also when the old track's tuning was saved.
            val applied = tuningCoordinator.applyTuning(
                threshold = threshold,
                minProb = minProb,
                maxProb = maxProb,
                ramp = ramp,
                highlightAnchorBranch = highlightAnchorBranch,
                highlightUpcomingJump = highlightUpcomingJump,
                justBackwards = justBackwards,
                minJumpDistancePercent = minJumpDistancePercent,
                removeSequentialBranches = removeSequentialBranches,
                audioMode = requestedAudioMode,
                audioModeWireValue = requestedAudioModeWireValue,
                audioModeIntensity = requestedIntensity
            )
            if (!applied) return@launch
            // Logged after the apply so a failed apply reports nothing. Casting reports the
            // same events: the phone is the only controller, and the cast status sync keeps
            // state.tuning matching the receiver, so the diff below stays authoritative.
            logTuningAnalytics(
                audioSettingsChanged = audioSettingsChanged,
                audioModeWireValue = requestedAudioModeWireValue,
                audioModeIntensity = requestedIntensity,
                previousTuning = currentTuning,
                nextTuning = currentTuning.withAppliedTuning(
                    threshold = threshold,
                    minProb = minProb,
                    maxProb = maxProb,
                    ramp = ramp,
                    highlightAnchorBranch = highlightAnchorBranch,
                    justBackwards = justBackwards,
                    minJumpDistancePercent = minJumpDistancePercent,
                    removeSequentialBranches = removeSequentialBranches,
                    randomBranchDeltaPercentScale = RANDOM_BRANCH_DELTA_PERCENT_SCALE
                ).copy(highlightUpcomingJump = highlightUpcomingJump)
            )
            if (audioSettingsChanged && !currentPlayback.isCasting &&
                (currentPlayback.isRunning || currentPlayback.isPaused)
            ) {
                engine.syncToPlaybackPosition()
            }
            if (audioSettingsChanged && !currentPlayback.isCasting) {
                _state.update {
                    it.copy(
                        playback = it.playback.copy(
                            jukeboxAudioMode = requestedAudioMode,
                            jukeboxAudioModeIntensity = requestedIntensity,
                            hasDisplayTitle = !it.playback.trackTitle.isNullOrBlank()
                        )
                    )
                }
                syncPlaybackServiceSession()
            }
        }
    }

    // audioSettingsChanged is already the web app's audio_mode firing rule: the mode changed,
    // or the intensity changed on a mode that has the slider.
    private fun logTuningAnalytics(
        audioSettingsChanged: Boolean,
        audioModeWireValue: String,
        audioModeIntensity: Int,
        previousTuning: TuningState,
        nextTuning: TuningState
    ) {
        if (audioSettingsChanged) {
            // The wire value actually applied is authoritative: while casting the picker
            // offers the receiver's own mode list, which can name modes the local engine
            // has no enum for.
            analytics.logAudioMode(
                audioMode = audioModeWireValue,
                intensity = analyticsAudioModeIntensity(audioModeWireValue, audioModeIntensity)
            )
        }
        analyticsChangedTuneControls(previousTuning, nextTuning).forEach(analytics::logTune)
    }

    fun resetBranchTuningDefaults() {
        viewModelScope.launch {
            // No analytics here: the web app fires `tune` only from the apply path, so a
            // reset that changes six controls deliberately reports nothing.
            tuningCoordinator.resetBranchTuningDefaults()
        }
    }

    fun resetAudioModeDefaults() {
        viewModelScope.launch {
            val currentPlayback = state.value.playback
            if (currentPlayback.isCasting) {
                // Reuses the reset builder's already-off test so a no-op reset reports
                // nothing, matching the narrower guard on the local branch below.
                if (buildCastAudioModeResetParams(currentPlayback.castAudioModeWireValue) != null) {
                    analytics.logAudioMode(JukeboxAudioMode.Off.wireValue, intensity = null)
                }
                tuningCoordinator.resetCastAudioModeDefaults()
                return@launch
            }
            val resetAudioMode = currentPlayback.playMode == PlaybackMode.Jukebox &&
                (
                    currentPlayback.jukeboxAudioMode != JukeboxAudioMode.Off ||
                        currentPlayback.jukeboxAudioModeIntensity != AudioModeIntensity.DEFAULT
                    )
            if (!resetAudioMode) {
                return@launch
            }
            // Narrower than the resetAudioMode guard on purpose: that one also covers a
            // stale non-default intensity on an already-off mode, where nothing is turned off.
            if (currentPlayback.jukeboxAudioMode != JukeboxAudioMode.Off) {
                analytics.logAudioMode(JukeboxAudioMode.Off.wireValue, intensity = null)
            }
            lastCowbellBeatsPlayed = -1
            controller.setJukeboxAudioMode(JukeboxAudioMode.Off)
            if (currentPlayback.isRunning || currentPlayback.isPaused) {
                engine.syncToPlaybackPosition()
            }
            _state.update {
                it.copy(
                    playback = it.playback.copy(
                        jukeboxAudioMode = JukeboxAudioMode.Off,
                        jukeboxAudioModeIntensity = AudioModeIntensity.DEFAULT,
                        hasDisplayTitle = !it.playback.trackTitle.isNullOrBlank()
                    )
                )
            }
            syncPlaybackServiceSession()
            // The auto-saved tuning bundles am/ai; re-persist after the state update so a
            // reload doesn't restore the just-reset audio mode.
            tuningCoordinator.commitCurrentTuning()
        }
    }

    fun handleDeepLink(uri: Uri?) {
        val uriString = uri?.toString()
        if (uriString == null) {
            // An intent carrying no data names no deep link. Drop one still waiting rather than
            // replaying it, and leave a share that arrived on the same intent alone.
            if (pendingExternalIntent is PendingExternalIntent.DeepLink) {
                pendingExternalIntent = null
            }
            return
        }
        // A share still waiting for readiness is content the user handed the app, so it only gives
        // up its turn to a link that actually takes over. A link naming no track hands it back.
        val displacedShare = pendingExternalIntent?.takeUnless { it is PendingExternalIntent.DeepLink }
        pendingExternalIntent = PendingExternalIntent.DeepLink(uriString)
        val abandoned = consumePendingExternalIntentIfReady()
        if (abandoned && displacedShare != null) {
            pendingExternalIntent = displacedShare
            consumePendingExternalIntentIfReady()
        }
    }

    /** Entry point for text sent to the app by the share sheet. */
    fun handleSharedText(sharedText: String?, sharedSubject: String? = null) {
        if (sharedText.isNullOrBlank() && sharedSubject.isNullOrBlank()) return
        pendingExternalIntent = PendingExternalIntent.SharedText(sharedText, sharedSubject)
        consumePendingExternalIntentIfReady()
    }

    /** Entry point for an audio file sent to the app by the share sheet. */
    fun handleSharedAudio(uri: Uri) {
        pendingExternalIntent = PendingExternalIntent.SharedAudio(uri)
        consumePendingExternalIntentIfReady()
    }

    fun refreshCacheSize() {
        playbackCoordinator.refreshCacheSize()
    }

    fun clearCache() {
        appLifecycleCoordinator.clearCache()
    }

    fun openListenTab() {
        applyActiveTab(TabId.Play, recordHistory = true)
    }

    fun dismissVersionUpdatePrompt() {
        _state.update { it.copy(versionUpdatePrompt = null) }
    }

    fun showWhatsNewFromSettings() {
        _state.update {
            it.copy(
                whatsNewPrompt = buildWhatsNewPrompt(
                    versionCode = BuildConfig.VERSION_CODE,
                    versionName = BuildConfig.VERSION_NAME
                )
            )
        }
    }

    fun dismissWhatsNew() {
        val dismissedVersionCode = state.value.whatsNewPrompt?.versionCode ?: BuildConfig.VERSION_CODE
        _state.update {
            stateAfterWhatsNewDismissed(
                state = it,
                dismissedVersionCode = dismissedVersionCode
            )
        }
        viewModelScope.launch {
            preferences.setWhatsNewVersionCode(dismissedVersionCode)
        }
    }

    private fun recoverLoadingStateOnForeground() {
        val current = state.value
        val playback = current.playback
        val isTrackLoadInProgress =
            playback.analysisInFlight || playback.analysisCalculating || playback.audioLoading
        if (!isTrackLoadInProgress) {
            return
        }
        when (current.appMode) {
            AppMode.Server -> recoverServerLoadingOnForeground(current, playback)
            AppMode.Local -> recoverLocalLoadingOnForeground()
            null -> Unit
        }
    }

    /**
     * Act on whatever the app was handed from outside, once the state that decides its fate has
     * settled. Both deep links and shares wait here, so a collector that changes readiness has one
     * function to call rather than a per-mechanism list to keep up with.
     *
     * Readiness is not uniform, and deliberately so. A listen link carries a track id rather than a
     * user-supplied source, so it needs no user-source config to be settled. A tapped one needs only
     * a server URL — it is the user aiming the app at that track. A shared one still answers to the
     * app-mode gate, so a share arriving in Local mode is refused rather than quietly pulling the
     * app back to the server behind it. Anything else in a share is a user source and waits for all
     * three; unsettled state holds it rather than rejecting it with the wrong reason.
     *
     * Returns true when the pending intent was dropped without producing any outcome, so a caller
     * that displaced something to make room can hand the slot back.
     */
    private fun consumePendingExternalIntentIfReady(): Boolean {
        val pending = pendingExternalIntent ?: return false
        if (!savedPlaylistLoaded || !appModeLoaded) return false
        val current = state.value
        val serverUrlReady = current.baseUrl.isNotBlank()
        val listenLinkReady = serverUrlReady && when (pending) {
            is PendingExternalIntent.DeepLink -> true
            else -> current.appMode == AppMode.Server
        }
        val sharedCandidates = when (pending) {
            is PendingExternalIntent.DeepLink -> listOf(pending.uriString)
            is PendingExternalIntent.SharedText ->
                sharedSourceCandidates(pending.text, pending.subject)
            is PendingExternalIntent.SharedAudio -> emptyList()
        }
        if (listenLinkReady && sharedCandidates.any { listenLinkCoordinator.handleDeepLink(it) }) {
            pendingExternalIntent = null
            return false
        }
        if (pending is PendingExternalIntent.DeepLink) {
            // A deep link that names no listen track has nowhere else to go.
            if (serverUrlReady) {
                pendingExternalIntent = null
                return true
            }
            return false
        }
        val readiness = resolveShareReadiness(
            showAppModeGate = current.showAppModeGate,
            appMode = current.appMode,
            baseUrlLoaded = baseUrlLoaded,
            baseUrl = current.baseUrl,
            serverConfigPending = serverConfigState == ServerConfigState.Pending
        )
        when (readiness) {
            ShareReadiness.Wait -> return false
            ShareReadiness.NotServerMode -> {
                pendingExternalIntent = null
                viewModelScope.launch { showToast(SHARE_NEEDS_SERVER_MODE_MESSAGE) }
                return false
            }
            ShareReadiness.NoServer -> {
                pendingExternalIntent = null
                viewModelScope.launch { showToast(SHARE_NO_SERVER_MESSAGE) }
                return false
            }
            ShareReadiness.Ready -> Unit
        }
        pendingExternalIntent = null
        when (pending) {
            is PendingExternalIntent.SharedText -> dispatchSharedText(sharedCandidates)
            is PendingExternalIntent.SharedAudio -> dispatchSharedAudio(pending.uri)
            is PendingExternalIntent.DeepLink -> Unit
        }
        return false
    }

    private fun dispatchSharedText(candidates: List<String>) {
        val sourceUrl = candidates.firstNotNullOfOrNull { normalizeSupportedSourceUrl(it) }
        if (sourceUrl == null) {
            viewModelScope.launch { showToast(SHARE_UNSUPPORTED_MESSAGE) }
            return
        }
        submitTrackUrl(sourceUrl.url, UserSourceEntryPoint.Share)
    }

    private fun dispatchSharedAudio(uri: Uri) {
        uploadTrackFile(uri, UserSourceEntryPoint.Share)
    }

    /**
     * Whether the server permits a user-supplied source right now. With no config to consult the
     * request goes out anyway so the server itself answers: its 403 carries the same message, and
     * an unreachable server reports a connection failure rather than a permission it never
     * expressed. A refusal is announced only for a share, which arrives from outside and has to say
     * why it was dropped; the UI never offers a control the server has disabled.
     */
    private fun allowsUserSource(
        allowed: Boolean,
        entryPoint: UserSourceEntryPoint,
        deniedMessage: UiText
    ): Boolean {
        if (allowed || serverConfigState == ServerConfigState.Missing) {
            return true
        }
        if (entryPoint == UserSourceEntryPoint.Share) {
            viewModelScope.launch { showToast(deniedMessage) }
        }
        return false
    }

    private fun recoverServerLoadingOnForeground(current: UiState, playback: PlaybackState) {
        val baseUrl = current.baseUrl.trim()
        val jobId = playback.lastJobId ?: return
        if (baseUrl.isBlank()) {
            return
        }
        if (remoteTrackLoadCoordinator.isRunning() || playbackCoordinator.hasActiveServerLoadWork()) {
            return
        }
        remoteTrackLoadCoordinator.launch {
            playbackCoordinator.setAnalysisQueued(
                playback.analysisProgress,
                playback.analysisMessage ?: UiText.Res(R.string.status_resuming_load)
            )
            try {
                val response = serverGateway.getAnalysis(baseUrl, jobId)
                val handled = remoteTrackLoadCoordinator.loadOrPoll(response, fallbackJobId = jobId)
                if (!handled) {
                    playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: IOException) {
                AppLog.warn(TAG, "Failed to recover server load state", error)
                val expected = error.isNotFound() || isOfflineNetworkFailure(error, hasNetwork)
                playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED, expected = expected)
            } catch (error: IllegalArgumentException) {
                AppLog.warn(TAG, "Failed to recover server load state", error)
                playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
            } catch (error: IllegalStateException) {
                AppLog.warn(TAG, "Failed to recover server load state", error)
                playbackCoordinator.setAnalysisError(ErrorDisplay.LOADING_FAILED)
            }
        }
    }

    private fun recoverLocalLoadingOnForeground() {
        if (localAnalysisCoordinator.isAnalysisRunning()) {
            return
        }
        playbackCoordinator.setAnalysisError(UiText.Res(R.string.error_analysis_interrupted))
    }

    private fun checkForAppUpdateOnce() {
        appLifecycleCoordinator.checkForAppUpdateOnce()
    }

    private fun maybeShowAutomaticWhatsNew() {
        val prompt = buildWhatsNewPrompt(
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME
        )
        _state.update { current ->
            if (
                shouldShowAutomaticWhatsNew(
                    showAppModeGate = current.showAppModeGate,
                    whatsNewVersionCodeLoaded = current.whatsNewVersionCodeLoaded,
                    lastShownVersionCode = current.lastShownWhatsNewVersionCode,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentPrompt = current.whatsNewPrompt
                )
            ) {
                current.copy(whatsNewPrompt = prompt)
            } else {
                current
            }
        }
    }

    private fun syncPlaybackServiceSession() {
        playbackCoordinator.syncPlaybackServiceSession()
    }

    private fun blockPlaybackChangeWhileLoading(showToast: Boolean = true): Boolean {
        if (!shouldBlockPlaybackChangeWhileLoading(state.value.playback)) {
            return false
        }
        if (showToast) {
            viewModelScope.launch { showToast(LOADING_LOCK_MESSAGE) }
        }
        return true
    }

    private fun syncCastNotification() {
        syncPlaybackServiceSession()
    }

    /**
     * In Server mode the report carries the configured server's origin, as the listen link
     * of the current track when one is loaded, so reports can be traced to the deployment
     * and track.
     *
     * Fire-and-forget: runs in [viewModelScope] so the submission and its result toast
     * survive the feedback dialog closing and activity recreation. A failed send is
     * reported by toast only; the text is not retained.
     */
    fun submitFeedback(feedback: String) {
        val form = state.value.feedbackForm ?: return
        val host = listenLinkCoordinator.buildFeedbackHost()
        viewModelScope.launch {
            val sent = feedbackClient.submit(
                form = form,
                feedback = feedback,
                appVersion = FeedbackClient.appVersionSummary(),
                deviceInfo = FeedbackClient.deviceSummary(),
                host = host
            )
            showToast(if (sent) FEEDBACK_SENT_MESSAGE else FEEDBACK_FAILURE_MESSAGE)
        }
    }

    private suspend fun showToast(message: UiText) {
        withContext(Dispatchers.Main) {
            val context = getApplication<Application>().appLocaleContext()
            val text = message.resolve(context.resources)
            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val TAG = "MainViewModel"
        private const val GITHUB_REPO_OWNER = "creightonlinza"
        private const val GITHUB_REPO_NAME = "forever-jukebox-android"
        private val LOADING_LOCK_MESSAGE: UiText = UiText.Res(R.string.toast_wait_for_loading)
        private val OUTPUT_DEVICE_UNAVAILABLE_MESSAGE: UiText = UiText.Res(R.string.error_output_device_unavailable)
        private const val SERVER_LOAD_NETWORK_MAX_ATTEMPTS = 3
        private const val SERVER_LOAD_NETWORK_BASE_RETRY_DELAY_MS = 2000L
        private const val NETWORK_RETURN_REPROBE_DELAY_MS = 5_000L
        private const val SERVER_DOWN_PROBE_INTERVAL_MS = 30_000L
        private const val RANDOM_BRANCH_DELTA_PERCENT_SCALE = 500.0
        private val SHARE_NEEDS_SERVER_MODE_MESSAGE: UiText = UiText.Res(R.string.share_needs_server_mode)
        private val SHARE_NO_SERVER_MESSAGE: UiText = UiText.Res(R.string.share_no_server)
        private val SHARE_URL_NOT_ALLOWED_MESSAGE: UiText = UiText.Res(R.string.common_link_not_allowed)
        private val SHARE_UPLOAD_NOT_ALLOWED_MESSAGE: UiText = UiText.Res(R.string.common_upload_not_allowed)
        private val SHARE_UNSUPPORTED_MESSAGE: UiText = UiText.Res(R.string.share_unsupported)
        private val CAST_QUEUE_FAILURE_MESSAGE: UiText = UiText.Res(R.string.cast_queue_failed)
        private val FEEDBACK_SENT_MESSAGE: UiText = UiText.Res(R.string.toast_feedback_sent)
        private val FEEDBACK_FAILURE_MESSAGE: UiText = UiText.Res(R.string.toast_feedback_failed)
    }
}

/** The queue-for-cast fields shared by the analysis-start and upload responses. */
private data class CastQueueResponse(
    val id: String?,
    val status: String?,
    val sourceProvider: String?,
    val error: String?,
    val errorCode: String?
)

private fun TrackAnalysisResult.toCastQueueResponse(): CastQueueResponse = CastQueueResponse(
    id = id,
    status = status,
    sourceProvider = sourceProvider,
    error = error,
    errorCode = errorCode
)

private fun TrackAnalysisStartResult.toCastQueueResponse(): CastQueueResponse = CastQueueResponse(
    id = id,
    status = status,
    sourceProvider = sourceProvider,
    error = error,
    errorCode = errorCode
)

// DNS and connect failures on Android frequently mean the OS is restricting the
// app's network access (doze, app standby, wifi/cellular handoff) rather than a
// server or connectivity outage, so they are worth retrying before surfacing.
internal fun isRetryableNetworkError(error: IOException): Boolean =
    error is UnknownHostException || error is ConnectException

// A network failure with no network on the device is not an app or server defect, so it records no non-fatal.
internal fun isOfflineNetworkFailure(error: IOException, hasNetwork: Boolean): Boolean =
    !hasNetwork && isRetryableNetworkError(error)

/** What a final server-load failure surfaces: the user-facing message, the throwable
 *  recorded with it, the diagnostics reason, and whether it is an expected offline failure (no non-fatal). */
internal data class ServerLoadFailureSurface(
    val message: UiText,
    val cause: Throwable,
    val reason: String,
    val expected: Boolean = false
)

/**
 * Attributes a final server-load failure. A restricted device can take down both
 * resources at once: the cached decode fails on the codec, then DNS fails on the
 * fallback fetch. The network error finishes the flow, but the blocked codec is the
 * root cause — blaming the network would send anyone debugging (or reading the
 * on-screen message) down the wrong path — so a memoed decode failure for the cached
 * job wins, carrying the network error as a suppressed exception.
 */
internal fun resolveServerLoadFailureSurface(
    error: IOException,
    cachedJobId: String?,
    cachedDecodeFailure: Throwable?,
    hasNetwork: Boolean
): ServerLoadFailureSurface {
    val retryableNetwork = isRetryableNetworkError(error)
    if (retryableNetwork && cachedDecodeFailure != null) {
        val rootError = IOException(
            "Cached decode blocked for $cachedJobId; network fallback also failed",
            cachedDecodeFailure
        ).apply { addSuppressed(error) }
        return ServerLoadFailureSurface(
            message = ErrorDisplay.LOADING_FAILED,
            cause = rootError,
            reason = cachedDecodeFailure.javaClass.simpleName
        )
    }
    return ServerLoadFailureSurface(
        message = if (retryableNetwork) UiText.Res(R.string.error_network) else ErrorDisplay.LOADING_FAILED,
        cause = error,
        reason = error.javaClass.simpleName,
        expected = isOfflineNetworkFailure(error, hasNetwork)
    )
}

/**
 * Where a user-supplied track came from. The submit paths resolve the server's user-source policy
 * themselves; this is only what a caller declares about itself, so a new entry point cannot forget
 * to apply the policy — at most it picks how a refusal reads.
 */
private enum class UserSourceEntryPoint {
    Ui,
    Share
}

/** Something the app was handed from outside, held until the app state can act on it. */
private sealed interface PendingExternalIntent {
    /** A tapped foreverjukebox link. */
    data class DeepLink(val uriString: String) : PendingExternalIntent

    data class SharedText(val text: String?, val subject: String?) : PendingExternalIntent

    data class SharedAudio(val uri: Uri) : PendingExternalIntent
}

/**
 * How much is known about the server's config. An `allowUserUrl` of false cannot by itself
 * distinguish a server that refuses user sources from one that has not been asked yet, and a
 * shared track needs that distinction to report the right reason.
 */
private enum class ServerConfigState {
    Pending,

    /** The config fetch finished without producing a config; let the server answer directly. */
    Missing,
    Loaded
}
