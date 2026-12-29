package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.AppMode
import com.foreverjukebox.app.data.FavoritePlayMode
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.SavedPlaylist
import com.foreverjukebox.app.data.SavedPlaylistTrack
import com.foreverjukebox.app.data.SavedPlaylistTrackType
import com.foreverjukebox.app.data.canonicalTrackId

internal const val MAX_PLAYLIST_TRACKS = 25

// Stored lastIndex of a playlist whose resume point was removed.
internal const val SAVED_PLAYLIST_NO_RESUME = -1

enum class PlaylistTrackType {
    Server,
    LocalCached
}

data class PlaylistTrack(
    val id: String,
    val type: PlaylistTrackType,
    val title: String?,
    val artist: String?,
    val tuningParams: String? = null,
    // Play mode the track should load in; null is the implicit jukebox default.
    val playMode: FavoritePlayMode? = null
)

data class JukeboxPlaylistState(
    val tracks: List<PlaylistTrack> = emptyList(),
    val currentIndex: Int = -1,
    // Position to resume from while the playlist is inactive after a restore; ignored
    // once a track is active.
    val resumeIndex: Int = -1
)

/** Identifies the loaded track as a playlist entry key. */
internal data class PlaylistTrackIdentity(
    val id: String,
    val type: PlaylistTrackType
)

/**
 * The loaded track as a playlist key, or null while nothing is playable yet.
 *
 * Settings captured after load are matched against this, so a capture that lands mid
 * track-switch — where the playlist has already moved on but playback still reports the
 * outgoing track — resolves to a key that no longer matches and is dropped.
 */
internal fun loadedPlaylistTrackIdentityOrNull(state: UiState): PlaylistTrackIdentity? {
    val playback = state.playback
    val hasLoadedTrack = (playback.audioLoaded && playback.analysisLoaded) || playback.hasCastTrack()
    if (!hasLoadedTrack) return null
    val trackId = playback.shareTrackIdOrNull() ?: return null
    return PlaylistTrackIdentity(
        id = canonicalTrackId(trackId) ?: trackId.trim(),
        type = if (state.appMode == AppMode.Local) {
            PlaylistTrackType.LocalCached
        } else {
            PlaylistTrackType.Server
        }
    )
}

internal fun JukeboxPlaylistState.isInitialized(): Boolean = tracks.isNotEmpty()

internal fun JukeboxPlaylistState.isActive(): Boolean {
    return currentIndex in tracks.indices
}

internal fun JukeboxPlaylistState.isInactiveSavedPlaylist(): Boolean {
    return tracks.isNotEmpty() && currentIndex == -1
}

internal fun JukeboxPlaylistState.currentTrack(): PlaylistTrack? {
    return tracks.getOrNull(currentIndex)
}

/** The entry "Continue listening" would resume, or null when active or out of range. */
internal fun JukeboxPlaylistState.resumeTrack(): PlaylistTrack? {
    if (isActive()) return null
    return tracks.getOrNull(resumeIndex)
}

/** The index worth persisting so the next launch can resume it, or null when there is none. */
internal fun JukeboxPlaylistState.persistedLastIndex(): Int? {
    if (isActive()) return currentIndex
    return resumeIndex.takeIf { it in tracks.indices }
}

internal fun singleTrackPlaylist(track: PlaylistTrack): JukeboxPlaylistState {
    return JukeboxPlaylistState(tracks = listOf(track), currentIndex = 0)
}

/**
 * Applies a load picked outside the playlist (top list, search, favorites, library).
 *
 * An active playlist swaps its current entry; otherwise the loaded track becomes a
 * one-track playlist, replacing any inactive saved playlist so the store always records
 * what is playing.
 */
internal fun JukeboxPlaylistState.adoptOutsideTrack(track: PlaylistTrack): JukeboxPlaylistState {
    if (isActive()) return replaceCurrentTrackWith(track)
    return singleTrackPlaylist(track)
}

/**
 * Applies a listen-link load, which keeps a multi-track playlist alive: a track already in
 * the list is activated, a new one is appended (overwriting the last slot when full) and
 * activated. Below two tracks the link simply becomes a one-track playlist.
 */
internal fun JukeboxPlaylistState.adoptPreservedTrack(track: PlaylistTrack): JukeboxPlaylistState {
    if (tracks.size < 2) return singleTrackPlaylist(track)
    val existingIndex = indexOfTrack(track)
    if (existingIndex >= 0) {
        val nextTracks = tracks.toMutableList()
        nextTracks[existingIndex] = tracks[existingIndex].withMetadataFrom(track)
        return copy(tracks = nextTracks, currentIndex = existingIndex)
    }
    val nextTracks = tracks.toMutableList()
    val nextIndex = if (nextTracks.size >= MAX_PLAYLIST_TRACKS) {
        nextTracks[MAX_PLAYLIST_TRACKS - 1] = track
        MAX_PLAYLIST_TRACKS - 1
    } else {
        nextTracks.add(track)
        nextTracks.lastIndex
    }
    return copy(tracks = nextTracks, currentIndex = nextIndex)
}

/** Clear keeps the playing track as the sole entry so it can still be resumed later. */
internal fun JukeboxPlaylistState.clearedKeepingCurrent(): JukeboxPlaylistState {
    val current = currentTrack() ?: return JukeboxPlaylistState()
    return singleTrackPlaylist(current)
}

internal fun JukeboxPlaylistState.indexOfTrack(track: PlaylistTrack): Int {
    return tracks.indexOfFirst { it.playlistKey == track.playlistKey }
}

internal fun JukeboxPlaylistState.containsTrack(track: PlaylistTrack): Boolean {
    return indexOfTrack(track) >= 0
}

internal fun initializePlaylist(
    current: PlaylistTrack,
    next: PlaylistTrack
): JukeboxPlaylistState {
    if (current.playlistKey == next.playlistKey) {
        return JukeboxPlaylistState(tracks = listOf(current), currentIndex = 0)
    }
    return JukeboxPlaylistState(tracks = listOf(current, next), currentIndex = 0)
}

// The entry an outside load replaces; ids in [loadedTrackIds] all name the playing song.
internal fun JukeboxPlaylistState.replacedTrackOrNull(
    track: PlaylistTrack,
    loadedTrackIds: Set<String>
): PlaylistTrack? {
    if (!shouldShowActivePlaylistControls(this)) return null
    val current = currentTrack() ?: return null
    val sameSong = current.playlistKey == track.playlistKey ||
        (current.id in loadedTrackIds && track.id in loadedTrackIds)
    return if (sameSong) null else current
}

internal enum class PlaylistAddRefusal { LoadTrackFirst, AlreadyAdded, Full }

// Why an add is refused, or null. Without a track only the checks that hold for any track run.
internal fun playlistAddRefusal(
    playlist: JukeboxPlaylistState,
    current: PlaylistTrack?,
    track: PlaylistTrack?
): PlaylistAddRefusal? {
    if (playlist.isInactiveSavedPlaylist()) return PlaylistAddRefusal.LoadTrackFirst
    if (!playlist.isInitialized()) {
        if (current == null) return PlaylistAddRefusal.LoadTrackFirst
        val duplicate = track != null && (current == track || initializePlaylist(current, track).tracks.size < 2)
        return if (duplicate) PlaylistAddRefusal.AlreadyAdded else null
    }
    if (track != null && playlist.containsTrack(track)) return PlaylistAddRefusal.AlreadyAdded
    return if (playlist.tracks.size >= MAX_PLAYLIST_TRACKS) PlaylistAddRefusal.Full else null
}

internal fun JukeboxPlaylistState.appendTrack(track: PlaylistTrack): JukeboxPlaylistState {
    if (!isInitialized() || containsTrack(track) || tracks.size >= MAX_PLAYLIST_TRACKS) {
        return this
    }
    return copy(tracks = tracks + track)
}

internal fun JukeboxPlaylistState.replaceCurrentTrackWith(track: PlaylistTrack): JukeboxPlaylistState {
    if (!isActive()) {
        return this
    }
    val existingIndex = indexOfTrack(track)
    if (existingIndex == currentIndex) {
        val mergedTrack = tracks[currentIndex].withMetadataFrom(track)
        if (mergedTrack == tracks[currentIndex]) {
            return this
        }
        val nextTracks = tracks.toMutableList()
        nextTracks[currentIndex] = mergedTrack
        return copy(tracks = nextTracks)
    }
    if (existingIndex >= 0) {
        val existingTrack = tracks[existingIndex].withMetadataFrom(track)
        val nextTracks = tracks.toMutableList()
        nextTracks[currentIndex] = existingTrack
        nextTracks.removeAt(existingIndex)
        val nextCurrentIndex = if (existingIndex < currentIndex) {
            currentIndex - 1
        } else {
            currentIndex
        }.coerceIn(nextTracks.indices)
        return copy(tracks = nextTracks, currentIndex = nextCurrentIndex)
    }
    val nextTracks = tracks.toMutableList()
    nextTracks[currentIndex] = track
    return copy(tracks = nextTracks)
}

/**
 * Writes tuning and play mode onto the current entry when it is still the loaded track.
 *
 * Unlike [replaceCurrentTrackWith] this sets both fields outright, so a tuning reset clears
 * the entry and a switch back to jukebox demotes an autocanonizer entry — neither of which
 * the metadata merge can express.
 */
internal fun JukeboxPlaylistState.withCurrentTrackSettings(
    trackId: String,
    type: PlaylistTrackType,
    tuningParams: String?,
    playMode: FavoritePlayMode?
): JukeboxPlaylistState {
    val current = currentTrack() ?: return this
    if (current.playlistKey != playlistKeyOf(type, trackId)) {
        return this
    }
    val normalizedTuningParams = tuningParams.takeIfNotBlank()
    if (current.tuningParams == normalizedTuningParams && current.playMode == playMode) {
        return this
    }
    val nextTracks = tracks.toMutableList()
    nextTracks[currentIndex] = current.copy(
        tuningParams = normalizedTuningParams,
        playMode = playMode
    )
    return copy(tracks = nextTracks)
}

/** The tuning [withCurrentTrackSettings] saved on the current entry, when it is the loaded server track. */
internal fun currentPlaylistServerTrackTuningParams(state: UiState): String? {
    if (!state.playlist.isActive()) return null
    val identity = loadedPlaylistTrackIdentityOrNull(state)
        ?.takeIf { it.type == PlaylistTrackType.Server }
        ?: return null
    return state.playlist.currentTrack()
        ?.takeIf { it.playlistKey == playlistKeyOf(identity.type, identity.id) }
        ?.tuningParams
}

internal fun JukeboxPlaylistState.selectTrackAt(index: Int): JukeboxPlaylistState {
    if (index !in tracks.indices) {
        return this
    }
    return copy(currentIndex = index)
}

// The playing position becomes the resume point, so "Continue listening" picks up where
// the deactivated session stopped.
internal fun JukeboxPlaylistState.deactivate(): JukeboxPlaylistState {
    if (!isActive()) {
        return this
    }
    return copy(currentIndex = -1, resumeIndex = currentIndex)
}

internal fun JukeboxPlaylistState.canRemoveTrackAt(index: Int): Boolean {
    return index in tracks.indices && index != currentIndex
}

// The current entry can be picked again only when its load failed.
internal fun JukeboxPlaylistState.canSelectTrackAt(
    index: Int,
    isAvailable: (PlaylistTrack) -> Boolean,
    currentEntryFailed: Boolean = false
): Boolean {
    return index in tracks.indices && (index != currentIndex || currentEntryFailed) && isAvailable(tracks[index])
}

internal fun JukeboxPlaylistState.removeTrackAt(index: Int): JukeboxPlaylistState {
    if (!canRemoveTrackAt(index)) {
        return this
    }
    val nextTracks = tracks.toMutableList().apply { removeAt(index) }
    val nextCurrentIndex = if (index < currentIndex) {
        currentIndex - 1
    } else {
        currentIndex
    }
    val nextResumeIndex = when {
        index == resumeIndex -> -1
        index < resumeIndex -> resumeIndex - 1
        else -> resumeIndex
    }
    return copy(tracks = nextTracks, currentIndex = nextCurrentIndex, resumeIndex = nextResumeIndex)
}

/**
 * Moves the entry at [from] to [to]. The current and resume positions follow their tracks,
 * so reordering never changes what is playing or what "Continue listening" resumes.
 */
internal fun JukeboxPlaylistState.moveTrack(from: Int, to: Int): JukeboxPlaylistState {
    if (from !in tracks.indices || to !in tracks.indices || from == to) {
        return this
    }
    val nextTracks = tracks.toMutableList().apply { add(to, removeAt(from)) }
    return copy(
        tracks = nextTracks,
        currentIndex = indexAfterMove(currentIndex, from, to),
        resumeIndex = indexAfterMove(resumeIndex, from, to)
    )
}

/**
 * The [moveTrack] arguments that carry the entry keyed [key] from its slot in [playlistKeys]
 * to its slot in [orderedKeys], or null when it is missing from either or has not moved.
 */
internal fun playlistMoveFor(
    playlistKeys: List<String>,
    orderedKeys: List<String>,
    key: String
): Pair<Int, Int>? {
    val from = playlistKeys.indexOf(key)
    val to = orderedKeys.indexOf(key)
    return if (from < 0 || to < 0 || from == to) null else from to to
}

private fun indexAfterMove(index: Int, from: Int, to: Int): Int = when {
    index == from -> to
    index in (from + 1)..to -> index - 1
    index in to until from -> index + 1
    else -> index
}

internal fun JukeboxPlaylistState.serverEntryFor(trackId: String): PlaylistTrack? =
    tracks.firstOrNull { it.isServerTrack(trackId) }

private fun PlaylistTrack.isServerTrack(trackId: String) =
    type == PlaylistTrackType.Server && canonicalTrackId(id) == trackId

// Tuning for a source id whose job is known: the job's entry decides, then the pick, then the favorite.
internal fun sourceJobTuning(
    jobEntry: PlaylistTrack?,
    pickedTuning: String?,
    favorites: List<FavoriteTrack>,
    jobId: String,
    sourceId: String
): String? =
    if (jobEntry != null) jobEntry.tuningParams else pickedTuning ?: favoriteTuningParams(favorites, jobId, sourceId)

// Renames entries stored under [legacyTrackId] to the job id; an existing job entry's settings win.
internal fun JukeboxPlaylistState.withServerTrackIdMigrated(
    legacyTrackId: String,
    jobTrackId: String,
    title: String?,
    artist: String?,
    tuningParams: String?
): JukeboxPlaylistState {
    val existingJobEntry = serverEntryFor(jobTrackId)
    return copy(
        tracks = tracks.map { track ->
            if (!track.isServerTrack(legacyTrackId)) return@map track
            val renamed = track.copy(
                id = jobTrackId,
                title = title.takeIfNotBlank() ?: track.title,
                artist = artist.takeIfNotBlank() ?: track.artist,
                tuningParams = tuningParams.takeIfNotBlank() ?: track.tuningParams
            )
            existingJobEntry?.let {
                renamed.copy(tuningParams = it.tuningParams, playMode = it.playMode)
            } ?: renamed
        }
    ).withoutDuplicateTracks()
}

/**
 * Collapses entries that share a playlist key, which the playlist UI keys its rows on. The
 * current entry, then the resume entry, then the earliest one survives in each group.
 */
internal fun JukeboxPlaylistState.withoutDuplicateTracks(): JukeboxPlaylistState {
    val keptIndexByKey = mutableMapOf<String, Int>()
    tracks.forEachIndexed { index, track -> keptIndexByKey.putIfAbsent(track.playlistKey, index) }
    resumeTrack()?.let { keptIndexByKey[it.playlistKey] = resumeIndex }
    currentTrack()?.let { keptIndexByKey[it.playlistKey] = currentIndex }
    return tracks.indices.reversed().fold(this) { playlist, index ->
        if (keptIndexByKey[tracks[index].playlistKey] == index) {
            playlist
        } else {
            playlist.removeTrackAt(index)
        }
    }
}

/**
 * Drops every entry for a deleted local track, so playlist navigation never lands on a track
 * that can no longer be opened. The current entry stays: its audio is already loaded and keeps
 * playing until the user moves on.
 */
internal fun JukeboxPlaylistState.withoutDeletedLocalTrack(localId: String): JukeboxPlaylistState {
    return tracks.indices.reversed().fold(this) { playlist, index ->
        val track = playlist.tracks[index]
        if (track.type == PlaylistTrackType.LocalCached && track.id == localId) {
            playlist.removeTrackAt(index)
        } else {
            playlist
        }
    }
}

// Skips pass over unavailable entries in the direction of travel and stop at either end of the list.
internal fun JukeboxPlaylistState.previousAvailableIndex(isAvailable: (PlaylistTrack) -> Boolean): Int? =
    if (isActive()) (currentIndex - 1 downTo 0).firstOrNull { isAvailable(tracks[it]) } else null

internal fun JukeboxPlaylistState.nextAvailableIndex(isAvailable: (PlaylistTrack) -> Boolean): Int? =
    if (isActive()) (currentIndex + 1..tracks.lastIndex).firstOrNull { isAvailable(tracks[it]) } else null

internal fun JukeboxPlaylistState.canSkipPrevious(isAvailable: (PlaylistTrack) -> Boolean): Boolean =
    previousAvailableIndex(isAvailable) != null

internal fun JukeboxPlaylistState.canSkipNext(isAvailable: (PlaylistTrack) -> Boolean): Boolean =
    nextAvailableIndex(isAvailable) != null

internal fun shouldShowPlaylistControls(playlist: JukeboxPlaylistState): Boolean {
    return playlist.tracks.size > 1
}

internal fun shouldShowActivePlaylistControls(playlist: JukeboxPlaylistState): Boolean {
    return shouldShowPlaylistControls(playlist) && playlist.isActive()
}

// True when the neighbor in the direction of travel is unavailable only because the server did not answer.
internal fun shouldProbeBeforePlaylistSkip(
    state: UiState,
    reachability: ServerReachabilityState,
    forward: Boolean
): Boolean {
    val playlist = state.playlist
    val neighbor = playlist.tracks.getOrNull(playlist.currentIndex + if (forward) 1 else -1) ?: return false
    return playlist.isActive() && reachability.hasNetwork && reachability.serverResponded == false &&
        !shouldBlockPlaybackChangeWhileLoading(state.playback) && !state.isPlaylistTrackAvailable(neighbor)
}

// What a skip saw before its probe; after the probe the skip runs only if none of it changed.
internal data class PlaylistSkipOrigin(
    val currentTrack: PlaylistTrack?,
    val playMode: PlaybackMode,
    val isRunning: Boolean
)

internal fun playlistSkipOrigin(state: UiState) = PlaylistSkipOrigin(
    currentTrack = state.playlist.tracks.getOrNull(state.playlist.currentIndex),
    playMode = state.playback.playMode,
    isRunning = state.playback.isRunning
)

internal fun shouldSkipAfterProbe(origin: PlaylistSkipOrigin, state: UiState): Boolean =
    origin == playlistSkipOrigin(state)

// Autocanonizer and Wub Machine tracks end; jukebox playback never does.
internal fun playlistIndexAfterTrackEnd(state: UiState, endedMode: PlaybackMode): Int? {
    if (state.playback.playMode != endedMode) return null
    return state.playlist.nextAvailableIndex(state::isPlaylistTrackAvailable)
}

/**
 * True when the Listen screen has nothing loaded or loading, either on the device or on a
 * connected cast session, so resume shortcuts can be offered.
 */
internal fun isListenScreenIdle(state: UiState): Boolean {
    val playback = state.playback
    return when (resolveListenContentMode(playback)) {
        ListenContentMode.Empty -> true
        ListenContentMode.Cast -> !playback.hasCastTrack() &&
            resolveCastScreenStatus(state.appMode, playback) == null
        ListenContentMode.LocalReady, ListenContentMode.None -> false
    }
}

internal fun shouldShowSavedPlaylistButton(state: UiState): Boolean {
    return isListenScreenIdle(state) &&
        state.playlist.isInactiveSavedPlaylist() &&
        shouldShowPlaylistControls(state.playlist)
}

internal fun shouldShowContinueListeningButton(state: UiState): Boolean {
    return isListenScreenIdle(state) && state.playlist.resumeTrack() != null
}

internal fun canContinueListening(state: UiState): Boolean =
    state.playlist.resumeTrack()?.let(state::isPlaylistTrackAvailable) == true

/**
 * Builds the stored form of [playlist], which only ever holds the current mode's tracks.
 *
 * Entries belonging to the other app mode are carried over from [previous] behind the
 * current ones, so a session in one mode never erases the playlist saved in the other and
 * lastIndex keeps addressing the current mode's list. A non-empty playlist with no resume
 * point stores [SAVED_PLAYLIST_NO_RESUME], keeping a deliberately cleared resume point
 * distinct from storage that predates lastIndex.
 */
internal fun mergedSavedPlaylist(
    previous: SavedPlaylist,
    playlist: JukeboxPlaylistState,
    appMode: AppMode?
): SavedPlaylist {
    val currentTracks = playlist.tracks.map { it.toSavedPlaylistTrack() }
    val currentModeType = when (appMode) {
        AppMode.Server -> SavedPlaylistTrackType.Server
        AppMode.Local -> SavedPlaylistTrackType.LocalCached
        null -> null
    }
    val otherModeTracks = previous.tracks.filter { it.type != currentModeType }
    val lastIndex = when {
        currentTracks.isEmpty() -> null
        else -> playlist.persistedLastIndex() ?: SAVED_PLAYLIST_NO_RESUME
    }
    return SavedPlaylist(tracks = currentTracks + otherModeTracks, lastIndex = lastIndex)
}

/**
 * Rebuilds the inactive playlist from storage for the current app mode.
 *
 * The saved lastIndex refers to the stored list; it is mapped onto the playable subset by
 * identity and falls back to the first track when absent or unplayable, so playlists
 * written before lastIndex existed still offer a resume point.
 */
internal fun restoredSavedPlaylistState(
    saved: SavedPlaylist,
    appMode: AppMode?,
    localCachedTracks: List<LocalCachedTrack>
): JukeboxPlaylistState {
    val savedTracks = saved.tracks.mapNotNull { it.toPlaylistTrack() }
    val playableTracks = playablePlaylistTracks(
        tracks = savedTracks,
        appMode = appMode,
        localCachedTracks = localCachedTracks
    )
    if (playableTracks.isEmpty()) return JukeboxPlaylistState()
    val resumeIndex = if (saved.lastIndex == SAVED_PLAYLIST_NO_RESUME) {
        -1
    } else {
        saved.lastIndex
            ?.let { savedTracks.getOrNull(it) }
            ?.let { track -> playableTracks.indexOfFirst { it.playlistKey == track.playlistKey } }
            ?.takeIf { it >= 0 }
            ?: 0
    }
    return JukeboxPlaylistState(tracks = playableTracks, currentIndex = -1, resumeIndex = resumeIndex)
        .withoutDuplicateTracks()
}

internal fun PlaylistTrack.toSavedPlaylistTrack(): SavedPlaylistTrack {
    return SavedPlaylistTrack(
        id = id,
        type = when (type) {
            PlaylistTrackType.Server -> SavedPlaylistTrackType.Server
            PlaylistTrackType.LocalCached -> SavedPlaylistTrackType.LocalCached
        },
        title = title,
        artist = artist,
        tuningParams = tuningParams,
        playMode = playMode
    )
}

internal fun SavedPlaylistTrack.toPlaylistTrack(): PlaylistTrack? {
    val normalizedId = id.trim()
    if (normalizedId.isBlank()) return null
    return PlaylistTrack(
        id = normalizedId,
        type = when (type) {
            SavedPlaylistTrackType.Server -> PlaylistTrackType.Server
            SavedPlaylistTrackType.LocalCached -> PlaylistTrackType.LocalCached
        },
        title = title,
        artist = artist,
        tuningParams = tuningParams,
        playMode = playMode
    )
}

/**
 * Builds a [PlaylistTrack] of [PlaylistTrackType.Server] from an arbitrary track id.
 *
 * Uses [canonicalTrackId] (not the narrower job-id check) so that ids sourced from
 * favorites — which may be YouTube source ids rather than 32-char job ids — are
 * accepted. Returns null only when the id can't be parsed as any known track id.
 */
internal fun serverPlaylistTrack(
    trackId: String,
    title: String?,
    artist: String?,
    tuningParams: String?,
    playMode: FavoritePlayMode? = null
): PlaylistTrack? {
    val canonical = canonicalTrackId(trackId) ?: return null
    return PlaylistTrack(
        id = canonical,
        type = PlaylistTrackType.Server,
        title = title.takeIfNotBlank(),
        artist = artist.takeIfNotBlank(),
        tuningParams = tuningParams?.takeIf { it.isNotBlank() },
        playMode = playMode
    )
}

internal fun playablePlaylistTracks(
    tracks: List<PlaylistTrack>,
    appMode: AppMode?,
    localCachedTracks: List<LocalCachedTrack>
): List<PlaylistTrack> {
    return when (appMode) {
        AppMode.Server -> tracks.filter { it.type == PlaylistTrackType.Server }
        AppMode.Local -> {
            val cachedIds = localCachedTracks.mapTo(mutableSetOf()) { it.localId }
            tracks.filter { it.type == PlaylistTrackType.LocalCached && it.id in cachedIds }
        }
        null -> emptyList()
    }
}

private fun playlistKeyOf(type: PlaylistTrackType, id: String): String = "${type.name}:${id.trim()}"

internal val PlaylistTrack.playlistKey: String
    get() = playlistKeyOf(type, id)

private fun PlaylistTrack.withMetadataFrom(incoming: PlaylistTrack): PlaylistTrack {
    return copy(
        title = incoming.title.takeIfNotBlank() ?: title,
        artist = incoming.artist.takeIfNotBlank() ?: artist,
        // A string with no known tuning key is no tuning, so the entry keeps its own.
        tuningParams = incoming.tuningParams?.takeIf(TuningParamsCodec::hasKnownKey) ?: tuningParams,
        playMode = incoming.playMode ?: playMode
    )
}

private fun String?.takeIfNotBlank(): String? = this?.trim()?.takeIf { it.isNotBlank() }
