package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.AppPreferences
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.canonicalTrackId
import com.foreverjukebox.app.data.sanitizeMaxFavorites
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class FavoritesController(
    private val scope: CoroutineScope,
    private val serverGateway: ServerGateway,
    private val preferences: AppPreferences,
    private val getState: () -> UiState,
    private val updateState: ((UiState) -> UiState) -> Unit,
    private val showToast: suspend (UiText) -> Unit
) {
    private var favoritesSyncHydratedFor: String? = null
    private var pendingSyncDelta: FavoritesDelta? = null
    private var syncInFlight = false
    private var listenToggleSyncInFlight = false
    private var runtimeGeneration = 0L
    private var refreshFavoritesJob: Job? = null
    private var createSyncCodeJob: Job? = null
    private var hydrateFavoritesJob: Job? = null
    private var syncFavoritesJob: Job? = null

    fun resetRuntimeState() {
        runtimeGeneration += 1
        favoritesSyncHydratedFor = null
        pendingSyncDelta = null
        syncInFlight = false
        listenToggleSyncInFlight = false
        refreshFavoritesJob?.cancel()
        refreshFavoritesJob = null
        createSyncCodeJob?.cancel()
        createSyncCodeJob = null
        hydrateFavoritesJob?.cancel()
        hydrateFavoritesJob = null
        syncFavoritesJob?.cancel()
        syncFavoritesJob = null
        updateState {
            it.copy(
                favoritesSyncLoading = false,
                listenFavoriteToggleInFlight = false
            )
        }
    }

    fun refreshFavoritesFromSync() {
        refreshFavoritesJob?.cancel()
        refreshFavoritesJob = scope.launch {
            val state = getState()
            if (!state.allowFavoritesSync) {
                showToast(UiText.Res(R.string.favorites_sync_disabled))
                return@launch
            }
            if (state.favoritesSyncCode.isNullOrBlank()) {
                showToast(UiText.Res(R.string.favorites_create_or_enter_code))
                return@launch
            }
            val snapshot = currentSyncSnapshot(requireCode = true) ?: return@launch
            updateState { it.copy(favoritesSyncLoading = true) }
            try {
                val result = fetchFavoritesFromSync(snapshot)
                if (!isSnapshotCurrent(snapshot)) {
                    return@launch
                }
                if (result == null) {
                    showToast(UiText.Res(R.string.favorites_sync_failed))
                } else {
                    updateFavorites(result, sync = false)
                    favoritesSyncHydratedFor = snapshot.code
                    showToast(UiText.Res(R.string.favorites_refreshed))
                }
            } finally {
                if (isSnapshotCurrent(snapshot, requireCodeMatch = false)) {
                    updateState { it.copy(favoritesSyncLoading = false) }
                }
            }
        }
    }

    fun createFavoritesSyncCode() {
        createSyncCodeJob?.cancel()
        createSyncCodeJob = scope.launch {
            val state = getState()
            if (!state.allowFavoritesSync) {
                showToast(UiText.Res(R.string.favorites_sync_disabled))
                return@launch
            }
            val baseUrl = state.baseUrl
            if (baseUrl.isBlank()) {
                showToast(UiText.Res(R.string.favorites_base_url_required))
                return@launch
            }
            val snapshot = currentSyncSnapshot(requireCode = false) ?: return@launch
            try {
                val favorites = state.favorites
                val response = serverGateway.createFavoritesSync(
                    baseUrl = baseUrl,
                    favorites = favorites,
                    maxFavorites = state.maxFavorites
                )
                if (!isSnapshotCurrent(snapshot, requireCodeMatch = false)) {
                    return@launch
                }
                val code = response.code ?: return@launch
                preferences.setFavoritesSyncCode(code)
                favoritesSyncHydratedFor = code.trim().lowercase()
                val normalized = normalizeFavorites(response.favorites)
                if (normalized.isNotEmpty()) {
                    updateFavorites(normalized, sync = false)
                }
                showToast(UiText.Res(R.string.favorites_synced))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                showToast(UiText.Res(R.string.favorites_sync_failed))
            }
        }
    }

    suspend fun fetchFavoritesPreview(code: String): List<FavoriteTrack>? {
        val snapshot = currentSyncSnapshot(codeOverride = code, requireCode = true) ?: return null
        val favorites = fetchFavoritesFromSync(snapshot) ?: return null
        if (!isSnapshotCurrent(snapshot, requireCodeMatch = false)) {
            return null
        }
        return favorites
    }

    fun applyFavoritesSync(code: String, favorites: List<FavoriteTrack>) {
        scope.launch {
            val state = getState()
            if (!state.allowFavoritesSync) {
                showToast(UiText.Res(R.string.favorites_sync_disabled))
                return@launch
            }
            val snapshot = currentSyncSnapshot(requireCode = false) ?: return@launch
            if (!isSnapshotCurrent(snapshot, requireCodeMatch = false)) {
                return@launch
            }
            preferences.setFavoritesSyncCode(code)
            favoritesSyncHydratedFor = code.trim().lowercase()
            updateFavorites(normalizeFavorites(favorites), sync = false)
        }
    }

    fun updateFavorites(
        favorites: List<FavoriteTrack>,
        sync: Boolean = true,
        fromListenToggle: Boolean = false
    ) {
        val previous = getState().favorites
        val normalized = normalizeFavorites(favorites)
        updateState { it.copy(favorites = normalized) }
        scope.launch {
            preferences.setFavorites(normalized)
        }
        if (!sync) {
            return
        }
        val delta = computeFavoritesDelta(previous, normalized)
        if (delta.isNoop()) {
            return
        }
        scheduleFavoritesSync(delta, fromListenToggle)
    }

    fun maybeHydrateFavoritesFromSync() {
        val state = getState()
        val code = state.favoritesSyncCode?.trim()?.lowercase()
        val baseUrl = state.baseUrl.trim()
        if (code.isNullOrBlank() || baseUrl.isBlank() || !state.allowFavoritesSync) {
            return
        }
        if (favoritesSyncHydratedFor == code) {
            return
        }
        favoritesSyncHydratedFor = code
        val snapshot = currentSyncSnapshot(codeOverride = code, requireCode = true) ?: return
        hydrateFavoritesJob?.cancel()
        hydrateFavoritesJob = scope.launch {
            val favorites = fetchFavoritesFromSync(snapshot)
            if (!isSnapshotCurrent(snapshot)) {
                return@launch
            }
            if (favorites == null) {
                favoritesSyncHydratedFor = null
                showToast(UiText.Res(R.string.favorites_sync_failed))
                return@launch
            }
            updateFavorites(favorites, sync = false)
        }
    }

    private fun scheduleFavoritesSync(delta: FavoritesDelta, fromListenToggle: Boolean = false) {
        val state = getState()
        if (!state.allowFavoritesSync) {
            return
        }
        val snapshot = currentSyncSnapshot(requireCode = true) ?: return
        if (fromListenToggle) {
            listenToggleSyncInFlight = true
            updateState { it.copy(listenFavoriteToggleInFlight = true) }
        }
        if (syncInFlight) {
            pendingSyncDelta = delta
            return
        }
        syncInFlight = true
        syncFavoritesJob?.cancel()
        syncFavoritesJob = scope.launch {
            syncFavoritesToBackend(snapshot, delta)
        }
    }

    private suspend fun syncFavoritesToBackend(snapshot: SyncSnapshot, delta: FavoritesDelta) {
        try {
            val state = getState()
            if (!state.allowFavoritesSync || !isSnapshotCurrent(snapshot)) {
                return
            }
            val code = snapshot.code ?: return
            val serverFavorites = fetchFavoritesFromSync(snapshot) ?: return
            if (!isSnapshotCurrent(snapshot)) {
                return
            }
            val merged = applyFavoritesDelta(serverFavorites, delta)
            val response = serverGateway.updateFavoritesSync(
                baseUrl = snapshot.baseUrl,
                code = code,
                favorites = merged,
                maxFavorites = state.maxFavorites
            )
            if (!isSnapshotCurrent(snapshot)) {
                return
            }
            val normalized = normalizeFavorites(response.favorites)
            if (normalized.isNotEmpty()) {
                updateFavorites(normalized, sync = false)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (isSnapshotCurrent(snapshot, requireCodeMatch = false)) {
                showToast(UiText.Res(R.string.favorites_sync_failed))
            }
        } finally {
            syncInFlight = false
            val pending = pendingSyncDelta
            pendingSyncDelta = null
            if (pending != null && !pending.isNoop() && isSnapshotCurrent(snapshot)) {
                scheduleFavoritesSync(pending)
            } else if (listenToggleSyncInFlight) {
                listenToggleSyncInFlight = false
                if (snapshot.generation == runtimeGeneration) {
                    updateState { it.copy(listenFavoriteToggleInFlight = false) }
                }
            }
        }
    }

    private fun applyFavoritesDelta(
        serverFavorites: List<FavoriteTrack>,
        delta: FavoritesDelta
    ): List<FavoriteTrack> {
        return normalizeFavorites(mergeFavoritesDelta(serverFavorites, delta))
    }

    fun normalizeFavorites(
        items: List<FavoriteTrack>,
        maxFavorites: Int = sanitizeMaxFavorites(getState().maxFavorites)
    ): List<FavoriteTrack> {
        val normalized = items.mapNotNull { item ->
            val uniqueSongId = canonicalTrackId(item.uniqueSongId) ?: return@mapNotNull null
            item.copy(
                uniqueSongId = uniqueSongId,
                artist = item.artist,
                tuningParams = TuningParamsCodec.stripHighlightAnchorParam(item.tuningParams)
            )
        }
        return sortFavorites(normalized).take(sanitizeMaxFavorites(maxFavorites))
    }

    private suspend fun fetchFavoritesFromSync(snapshot: SyncSnapshot): List<FavoriteTrack>? {
        val state = getState()
        if (!state.allowFavoritesSync) return null
        val code = snapshot.code ?: return null
        return try {
            serverGateway.fetchFavoritesSync(snapshot.baseUrl, code)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    private fun currentSyncSnapshot(
        codeOverride: String? = null,
        requireCode: Boolean
    ): SyncSnapshot? {
        val state = getState()
        val baseUrl = state.baseUrl.trim()
        if (baseUrl.isBlank()) {
            return null
        }
        val code = normalizeSyncCode(codeOverride ?: state.favoritesSyncCode)
        if (requireCode && code == null) {
            return null
        }
        return SyncSnapshot(
            generation = runtimeGeneration,
            baseUrl = baseUrl,
            code = code
        )
    }

    private fun isSnapshotCurrent(snapshot: SyncSnapshot, requireCodeMatch: Boolean = true): Boolean {
        if (snapshot.generation != runtimeGeneration) {
            return false
        }
        val state = getState()
        if (state.baseUrl.trim() != snapshot.baseUrl) {
            return false
        }
        if (!requireCodeMatch) {
            return true
        }
        return normalizeSyncCode(state.favoritesSyncCode) == snapshot.code
    }

    private fun normalizeSyncCode(code: String?): String? {
        return code?.trim()?.lowercase()?.ifBlank { null }
    }

    fun sortFavorites(items: List<FavoriteTrack>): List<FavoriteTrack> {
        val deduped = items.distinctBy { canonicalTrackId(it.uniqueSongId) ?: it.uniqueSongId }
        return deduped.sortedWith(
            compareBy<FavoriteTrack, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.artist }
        )
    }

    private data class SyncSnapshot(
        val generation: Long,
        val baseUrl: String,
        val code: String?
    )
}

internal data class FavoritesDelta(
    val added: List<FavoriteTrack>,
    val removedIds: Set<String>,
    // Entries the server already holds under the same id whose contents changed here, kept apart
    // from [added] because the merge has to overwrite the server's copy rather than skip it.
    val updated: List<FavoriteTrack> = emptyList()
)

internal fun FavoritesDelta.isNoop(): Boolean {
    return added.isEmpty() && removedIds.isEmpty() && updated.isEmpty()
}

private val FavoriteTrack.syncKey: String
    get() = canonicalTrackId(uniqueSongId) ?: uniqueSongId

/** What this device changed since [previous], expressed against the ids the server holds. */
internal fun computeFavoritesDelta(
    previous: List<FavoriteTrack>,
    next: List<FavoriteTrack>
): FavoritesDelta {
    val prevMap = previous.associateBy { it.syncKey }
    val nextMap = next.associateBy { it.syncKey }
    val added = next.filter { !prevMap.containsKey(it.syncKey) }
    val removedIds = prevMap.keys.filterNot { nextMap.containsKey(it) }.toSet()
    val updated = next.filter { item ->
        val previousItem = prevMap[item.syncKey]
        previousItem != null && previousItem != item
    }
    return FavoritesDelta(added = added, removedIds = removedIds, updated = updated)
}

/**
 * The server's list with this device's changes replayed onto it, so a sync carries what changed
 * here without discarding what another device added in the meantime.
 */
internal fun mergeFavoritesDelta(
    serverFavorites: List<FavoriteTrack>,
    delta: FavoritesDelta
): List<FavoriteTrack> {
    val updatedByKey = delta.updated.associateBy { it.syncKey }
    val kept = serverFavorites.mapNotNull { favorite ->
        when (favorite.syncKey) {
            in delta.removedIds -> null
            else -> updatedByKey[favorite.syncKey] ?: favorite
        }
    }
    val keptKeys = kept.map { it.syncKey }.toSet()
    // An edit naming a favorite the server no longer holds still describes one this device has, so
    // it is carried across rather than dropped, which would delete it here on the response.
    val restored = delta.updated.filterNot { it.syncKey in keptKeys }
    return kept + restored + delta.added.filterNot { it.syncKey in keptKeys }
}
