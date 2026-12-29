package com.foreverjukebox.app.ui

import androidx.annotation.StringRes
import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.FavoriteSourceType
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.canonicalTrackId
import com.foreverjukebox.app.data.favoriteSourceTypeFromProvider
import com.foreverjukebox.app.data.sanitizeMaxFavorites
import com.foreverjukebox.app.engine.Edge
import com.foreverjukebox.app.engine.JukeboxState
import com.foreverjukebox.app.engine.UpcomingJump
import com.foreverjukebox.app.engine.VisualizationData
import com.foreverjukebox.app.visualization.JumpLine
import java.time.OffsetDateTime

enum class FavoriteToggleResult {
    Added,
    Updated,
    Removed,
    LimitReached,
    BlockedInFlight,
    NoTrack
}

// The UI offers a non-admin delete for this long after the job was created.
internal const val DELETE_WINDOW_MS = 30L * 60L * 1000L

internal fun parseCreatedAtEpochMs(createdAt: String?): Long? {
    val raw = createdAt?.trim().orEmpty()
    if (raw.isBlank()) return null
    return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
}

// A non-admin delete needs this app's delete token and a job inside the window.
internal fun isDeleteEligible(
    createdAtEpochMs: Long?,
    hasToken: Boolean,
    nowMs: Long = System.currentTimeMillis()
): Boolean = createdAtEpochMs != null && hasToken && nowMs - createdAtEpochMs <= DELETE_WINDOW_MS

// Offline, a server track loads only from the track cache; local mode never needs the server.
internal fun UiState.isServerTrackAvailable(trackId: String, offline: Boolean = this.offline): Boolean =
    appMode != AppMode.Server || !offline || serverTrackCache.isCached(trackId)

internal fun UiState.isPlaylistTrackAvailable(track: PlaylistTrack, offline: Boolean = this.offline): Boolean =
    track.type != PlaylistTrackType.Server || isServerTrackAvailable(track.id, offline)

// The media session drops next/previous only without a network; a press in a guessed offline state probes first.
internal fun UiState.isPlaylistTrackAvailableForSession(track: PlaylistTrack): Boolean =
    isPlaylistTrackAvailable(track, offline = !hasNetwork)

internal fun hasRealFavoritesSyncPath(state: UiState): Boolean {
    return state.allowFavoritesSync && !state.favoritesSyncCode.isNullOrBlank()
}

internal fun shouldShowListenFavoriteSpinner(state: UiState): Boolean {
    return hasRealFavoritesSyncPath(state) && state.listenFavoriteToggleInFlight
}

internal fun shouldBlockListenFavoriteToggle(state: UiState): Boolean {
    return shouldShowListenFavoriteSpinner(state)
}

// Tuning has two sources of truth: the local engine when playing on-device, and the
// receiver-reported tuning state while casting (cast connect resets the local engine and
// cast tuning edits never reach it). Favorites, playlist entries, and share URLs must
// capture from whichever source is live, or tuning captured during a cast session is stale.
// While casting, a phone-only mode in [savedParams] is kept, as a cast commit keeps it.
internal fun tuningParamsForCurrentTrack(
    state: UiState,
    savedParams: String? = null,
    engineTuningParams: () -> String?
): String? {
    val playback = state.playback
    val live = if (playback.isCasting) liveTuningParams(state, savedParams) else engineTuningParams()
    if (!TuningParamsCodec.hasKnownKey(savedParams)) return live
    // The comparison skips a mode this app does not know, so one the receiver plays is captured.
    val unknownLiveMode = playback.isCasting && !isAudioModeOff(playback.castAudioModeWireValue) &&
        JukeboxAudioMode.fromWireValue(playback.castAudioModeWireValue) == null
    // Equivalent saved tuning stays, since it can hold an audio mode this app cannot play.
    val keepSaved = !unknownLiveMode && TuningParamsCodec.savedTuningParamsEquivalent(live, savedParams)
    return if (keepSaved) savedParams else live
}

// Whether a branch tuning reset would change anything. Listed field by field rather than derived
// from the saved-params string, so a future non-tuning param can never count as tuning.
// The jump highlights are sticky preferences that a reset keeps, so they never count.
// On device the visualization data leaves out an anchor on the track's own default edge, which a
// reset would not change. While casting the receiver reports even a default-edge anchor.
internal fun hasBranchTuningToReset(state: UiState): Boolean {
    val tuning = state.tuning
    val defaults = TuningState()
    val anchor = if (state.playback.isCasting) tuning.anchor else state.playback.vizData?.userAnchorEdgeId
    return tuning.threshold != null ||
        tuning.minProb != defaults.minProb ||
        tuning.maxProb != defaults.maxProb ||
        tuning.ramp != defaults.ramp ||
        tuning.justBackwards ||
        tuning.minJumpDistancePercent > 0 ||
        tuning.removeSequential ||
        tuning.deletedEdgeIds.isNotEmpty() ||
        anchor != null
}

// Drops a selection the rebuild filtered out, so it cannot come back with a later rebuild.
internal fun PlaybackState.withRebuiltVizData(vizData: VisualizationData?): PlaybackState {
    val rebuilt = copy(vizData = vizData)
    return rebuilt.copy(selectedEdgeId = rebuilt.selectedEdge()?.id)
}

internal fun PlaybackState.selectedEdge(): Edge? =
    selectedEdgeId?.let { id -> vizData?.edges?.firstOrNull { it.id == id } }

/** The branch [step] places after the selected one, wrapping at both ends; null without a selection. */
internal fun PlaybackState.adjacentEdgeId(step: Int): Int? {
    val edges = vizData?.edges ?: return null
    val index = edges.indexOfFirst { it.id == selectedEdgeId }
    return if (index < 0) null else edges[(index + step).mod(edges.size)].id
}

internal fun isAudioModeOff(wireValue: String): Boolean {
    val normalized = wireValue.trim().lowercase()
    return normalized.isEmpty() || normalized == JukeboxAudioMode.Off.wireValue
}

internal fun favoriteForCurrentTrack(state: UiState): FavoriteTrack? =
    favoriteForTrackIds(state.favorites, state.playback.reusableTrackIdsForMatching())

// The favorite saved under the first of [trackIds] that has one.
private fun favoriteForTrackIds(favorites: List<FavoriteTrack>, trackIds: Iterable<String?>): FavoriteTrack? =
    trackIds.mapNotNull(::canonicalTrackId).firstNotNullOfOrNull { trackId ->
        favorites.firstOrNull { canonicalTrackId(it.uniqueSongId) == trackId }
    }

// Tuning saved with a track's favorite, for a track picked outside the Favorites list.
internal fun favoriteTuningParams(
    favorites: List<FavoriteTrack>,
    jobId: String,
    youtubeId: String? = null
): String? = favoriteForTrackIds(favorites, listOf(jobId, youtubeId))?.tuningParams

// Renames favorites stored under [legacyTrackId] to the job id; a favorite already stored under the job id wins.
internal fun favoritesWithTrackIdMigrated(
    favorites: List<FavoriteTrack>,
    legacyTrackId: String,
    jobTrackId: String
): List<FavoriteTrack> {
    if (favorites.any { canonicalTrackId(it.uniqueSongId) == jobTrackId }) {
        return favoritesWithoutTrack(favorites, legacyTrackId) ?: favorites
    }
    return favorites.map {
        if (canonicalTrackId(it.uniqueSongId) == legacyTrackId) it.copy(uniqueSongId = jobTrackId) else it
    }
}

// Favorites minus every entry saved under trackId, or null when none matched.
internal fun favoritesWithoutTrack(
    favorites: List<FavoriteTrack>,
    trackId: String
): List<FavoriteTrack>? {
    val target = canonicalTrackId(trackId) ?: return null
    val remaining = favorites.filterNot { canonicalTrackId(it.uniqueSongId) == target }
    return remaining.takeIf { it.size != favorites.size }
}

// Web parity (favorites-actions.ts maybeAutoFavoriteUserSupplied): user-supplied tracks
// (upload or URL submission) are silently favorited once analysis succeeds. Silent no-op on
// duplicate or limit, artist falls back to "" (not "Unknown" — sync payloads are shared
// cross-platform), no playMode, and the caller logs no analytics event.
internal fun autoFavoriteForUserSuppliedTrack(
    state: UiState,
    responseJobId: String?,
    pendingJobId: String?,
    sourceProvider: String?,
    sourceId: String?,
    engineTuningParams: () -> String?
): FavoriteTrack? {
    val jobId = responseJobId ?: return null
    if (pendingJobId == null || jobId != pendingJobId) return null
    if (favoriteForCurrentTrack(state) != null) return null
    if (state.favorites.size >= sanitizeMaxFavorites(state.maxFavorites)) return null
    val playback = state.playback
    return FavoriteTrack(
        uniqueSongId = jobId,
        title = playback.trackTitle?.takeIf { it.isNotBlank() }.orEmpty(),
        artist = playback.trackArtist?.takeIf { it.isNotBlank() } ?: "",
        duration = playback.trackDurationSeconds,
        sourceType = favoriteSourceTypeFromProvider(sourceProvider)
            ?: if (!sourceId.isNullOrBlank()) FavoriteSourceType.Youtube else FavoriteSourceType.Upload,
        tuningParams = tuningParamsForCurrentTrack(state, engineTuningParams = engineTuningParams),
        playMode = null
    )
}

// Tuning as it stands right now, from whichever source is live. Unlike the capture path this
// reads no engine state, so it can be recomputed on every frame. While casting, a phone-only mode
// in [savedParams] counts as live, as a cast commit keeps it.
internal fun liveTuningParams(state: UiState, savedParams: String? = null): String? {
    val playback = state.playback
    val audioMode = if (playback.isCasting) {
        castCommitAudioMode(
            wireValue = playback.castAudioModeWireValue,
            intensity = playback.castAudioModeIntensity,
            savedParams = savedParams,
            receiverAudioModes = playback.castSupportedAudioModes
        )
    } else {
        SavedAudioMode(playback.jukeboxAudioMode.wireValue, playback.jukeboxAudioModeIntensity)
    }
    return TuningParamsCodec.buildSavedTuningParams(
        tuning = state.tuning,
        audioModeWireValue = audioMode.wireValue,
        audioModeIntensity = audioMode.intensity
    )
}

// A favorite stores the tuning and play mode captured when the star was set. The star carries a
// drift marker while the live track no longer matches that snapshot: restoring the saved settings
// clears it, and so does unfavoriting, which discards the stored tuning.
internal fun hasFavoriteTuningDrift(state: UiState, favorite: FavoriteTrack?): Boolean {
    if (favorite == null) {
        return false
    }
    val playback = state.playback
    // The receiver owns tuning while casting, and until it reports a status for the loaded track
    // the mirrored tuning state is the engine reset's default, which reads as drift.
    if (playback.isCasting && playback.castTotalBeats == null) {
        return false
    }
    if (favorite.playMode.toPlaybackMode() != playback.playMode) {
        return true
    }
    // The other modes keep the track's tuning but do not play it, so only the mode counts there.
    if (playback.playMode != PlaybackMode.Jukebox) {
        return false
    }
    return !TuningParamsCodec.savedTuningParamsEquivalent(
        liveTuningParams(state, favorite.tuningParams),
        favorite.tuningParams
    )
}

// Favorites after a tap on a drifted star. Every entry the track matches is updated under its stored
// id, as a track can match both its job id and an older source id.
internal fun favoritesUpdatedFromCurrentTrack(
    state: UiState,
    engineTuningParams: () -> String?
): List<FavoriteTrack> {
    val trackIds = state.playback.reusableTrackIdsForMatching()
    val playMode = state.playback.playMode.toFavoritePlayModeOrNull()
    val liveTuning = tuningParamsForCurrentTrack(
        state,
        favoriteForCurrentTrack(state)?.tuningParams,
        engineTuningParams
    )
    return state.favorites.map { favorite ->
        if (canonicalTrackId(favorite.uniqueSongId) in trackIds) {
            // Outside Jukebox (a stored mode) the star compares only the mode, so it saves only that.
            val tuningParams = if (playMode == null) liveTuning else favorite.tuningParams
            favorite.copy(tuningParams = tuningParams, playMode = playMode)
        } else {
            favorite
        }
    }
}

@StringRes
internal fun favoriteActionContentDescription(
    isFavorite: Boolean,
    hasTuningDrift: Boolean
): Int {
    return when {
        !isFavorite -> R.string.favorites_add
        hasTuningDrift -> R.string.favorites_update_saved_tuning
        else -> R.string.favorites_remove
    }
}

/** What a Wub Machine render in flight is doing, for the loading status and the play button. */
@StringRes
internal fun preparingWubMachineLabel(playback: PlaybackState): Int {
    return if (playback.wubLoadingSamples) R.string.loading_samples else R.string.playback_preparing_wub_machine
}
internal val WUB_MACHINE_FAILED_MESSAGE: UiText = UiText.Res(R.string.playback_wub_machine_failed)

@StringRes
internal fun playbackTransportContentDescription(playback: PlaybackState): Int {
    return when {
        playback.isPreparingSwing() -> R.string.playback_preparing_swing
        playback.isPreparingWubMachine() -> preparingWubMachineLabel(playback)
        playback.isRunning -> R.string.playback_pause
        playback.isPaused -> R.string.playback_resume
        else -> R.string.playback_play
    }
}

// The jump the visualization lights ahead: on-device playback with the highlight on.
internal fun visibleUpcomingJump(playback: PlaybackState, tuning: TuningState): UpcomingJump? =
    playback.upcomingJump.takeIf { tuning.highlightUpcomingJump && playback.isRunning && !playback.isCasting }

internal fun jumpLineForEngineState(engineState: JukeboxState, startedAt: Long): JumpLine? {
    val jumpFrom = engineState.lastJumpFromIndex ?: return null
    if (!engineState.lastJumped) return null
    val jumpTo = engineState.lastJumpToIndex ?: engineState.currentBeatIndex
    return JumpLine(jumpFrom, jumpTo, startedAt)
}

// Shared by the persistent playback bar and the fullscreen bottom controls so
// both render identical now-playing data.
internal fun nowPlayingLine(playback: PlaybackState): UiText {
    val title = playback.trackTitle?.takeIf { it.isNotBlank() } ?: return UiText.Res(R.string.common_app_name)
    val modeLabel = UiText.Res(playback.jukeboxAudioMode.label).takeIf {
        playback.playMode == PlaybackMode.Jukebox && playback.jukeboxAudioMode != JukeboxAudioMode.Off
    }
    val raw = UiText.Raw(title)
    val titled = modeLabel?.let { UiText.Res(R.string.notification_title_audio_mode, raw, it) } ?: raw
    val artist = playback.trackArtist
    return if (artist.isNullOrBlank()) titled else UiText.Res(R.string.playback_title_artist, titled, artist)
}

internal fun playbackSummaryLine(playback: PlaybackState): UiText? {
    // The cast receiver doesn't report listen time or beats played back to the sender, so these
    // local counters are stale while casting — hide the line entirely.
    if (playback.isCasting) {
        return null
    }
    // Only the jukebox counts beats; the other modes play linearly.
    return if (playback.playMode == PlaybackMode.Jukebox) {
        UiText.Res(R.string.playback_listen_time_beats_line, playback.listenTime, playback.beatsPlayed)
    } else {
        UiText.Res(R.string.playback_listen_time_line, playback.listenTime)
    }
}

internal fun shouldShowPlaybackBar(playback: PlaybackState): Boolean {
    return when (resolveListenContentMode(playback)) {
        ListenContentMode.LocalReady -> true
        ListenContentMode.Cast -> playback.hasCastTrack()
        ListenContentMode.Empty, ListenContentMode.None -> false
    }
}

internal const val TWO_PANE_MIN_WIDTH_DP = 840f
internal const val TWO_PANE_MIN_HEIGHT_DP = 480f
internal const val TWO_PANE_LEFT_MAX_WIDTH_DP = 480f

internal fun isTwoPaneWindow(widthDp: Float, heightDp: Float): Boolean =
    widthDp >= TWO_PANE_MIN_WIDTH_DP && heightDp >= TWO_PANE_MIN_HEIGHT_DP

internal fun leftPaneWidthDp(widthDp: Float): Float = minOf(widthDp / 2f, TWO_PANE_LEFT_MAX_WIDTH_DP)

// The right pane always shows Listen, so in two-pane mode a request for Play keeps the current tab.
internal fun tabForLayout(tab: TabId, current: UiState): TabId =
    if (current.twoPane && tab == TabId.Play) current.activeTab else tab

// An emptied Listen screen sends one column to a browse tab; two panes keep the tab on the left.
internal fun tabAfterListenReset(current: UiState, fallback: TabId): TabId =
    if (current.twoPane) current.activeTab else fallback

// The left pane shows the last browse tab visited before Play, or Home when there is none.
internal fun tabForTwoPaneEntry(mode: AppMode?, activeTab: TabId, history: List<TabId>): TabId {
    if (activeTab != TabId.Play) return activeTab
    return history.lastOrNull { it != TabId.Play } ?: defaultTabForMode(mode)
}

// One column opens Listen whenever the Listen screen is not idle.
internal fun tabForNarrowEntry(current: UiState): TabId =
    if (isListenScreenIdle(current)) current.activeTab else TabId.Play

// Removes and returns the Back target; in two-pane mode Back skips Play and the tab already shown.
internal fun popBackTab(history: ArrayDeque<TabId>, activeTab: TabId, twoPane: Boolean): TabId? {
    while (history.lastOrNull().let { it == activeTab || (twoPane && it == TabId.Play) }) {
        history.removeLast()
    }
    return history.removeLastOrNull()
}
