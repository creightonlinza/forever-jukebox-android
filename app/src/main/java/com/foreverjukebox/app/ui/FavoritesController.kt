package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.FavoritesStore
import com.foreverjukebox.app.data.FavoritesSyncBase
import com.foreverjukebox.app.data.canonicalJobId
import com.foreverjukebox.app.data.sanitizeMaxFavorites
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FavoritesController(
    private val scope: CoroutineScope,
    private val serverGateway: ServerGateway,
    private val preferences: FavoritesStore,
    private val getState: () -> UiState,
    private val updateState: ((UiState) -> UiState) -> Unit,
    private val showToast: suspend (UiText) -> Unit
) {
    // The sync code of the last sync that succeeded; a failure clears it so the next trigger syncs again.
    private var syncedFor: String? = null
    private var syncBase: FavoritesSyncBase? = null
    private var storedLoaded = false
    private var syncAgain = false
    private var manualSync = false
    private var runtimeGeneration = 0L
    private var syncJob: Job? = null
    private var createSyncCodeJob: Job? = null

    fun resetRuntimeState() {
        runtimeGeneration += 1
        syncedFor = null
        syncAgain = false
        manualSync = false
        syncJob?.cancel()
        syncJob = null
        createSyncCodeJob?.cancel()
        createSyncCodeJob = null
        updateState {
            it.copy(
                favoritesSyncLoading = false,
                listenFavoriteToggleInFlight = false
            )
        }
    }

    // Storage is read once at start; no sync runs before it, or an empty list would read as removals.
    fun onStored(favorites: List<FavoriteTrack>, base: FavoritesSyncBase?) {
        syncBase = base
        storedLoaded = true
        // The server limit is not known yet; a cut here would go to the server as removals.
        updateState { it.copy(favorites = normalizeFavorites(favorites, maxOf(favorites.size, 1))) }
        maybeHydrateFavoritesFromSync()
    }

    fun refreshFavoritesFromSync() {
        val state = getState()
        val problem = when {
            !state.allowFavoritesSync -> R.string.favorites_sync_disabled
            state.favoritesSyncCode.isNullOrBlank() -> R.string.favorites_create_or_enter_code
            else -> null
        }
        if (problem == null) requestSync(manual = true) else scope.launch { showToast(UiText.Res(problem)) }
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
                // A code entered while the request ran stays.
                if (!isSnapshotCurrent(snapshot)) {
                    return@launch
                }
                val code = normalizeSyncCode(response.code) ?: return@launch
                val confirmed = normalizeFavorites(response.favorites).ifEmpty { favorites }
                adoptSyncCode(snapshot.baseUrl, code, confirmed, favorites)
                showToast(UiText.Res(R.string.favorites_synced))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                showToast(UiText.Res(R.string.favorites_sync_failed))
            }
        }
    }

    /** Compares a code's cloud list with this device without changing either; null when the lookup failed. */
    suspend fun previewSyncCode(code: String): SyncCodePreview? {
        val snapshot = currentSyncSnapshot(codeOverride = code, requireCode = true) ?: return null
        val normalizedCode = snapshot.code ?: return null
        if (!getState().allowFavoritesSync) return null
        val cloud = try {
            normalizeFavorites(serverGateway.fetchFavoritesSync(snapshot.baseUrl, normalizedCode))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return null
        }
        if (!isSnapshotCurrent(snapshot, requireCodeMatch = false)) return null
        val state = getState()
        return SyncCodePreview(
            baseUrl = snapshot.baseUrl,
            code = normalizedCode,
            cloud = cloud,
            local = state.favorites,
            maxFavorites = sanitizeMaxFavorites(state.maxFavorites)
        )
    }

    /** Connects to the previewed code with its cloud list in place of the local one. */
    fun connectSyncCode(preview: SyncCodePreview) {
        adoptSyncCode(preview.baseUrl, preview.code, preview.cloud, preview.local)
    }

    /**
     * Adds this device's missing favorites to the cloud list, up to the limit, then connects to the code.
     * Returns a new preview, with nothing changed, when more would be dropped than [shown] said.
     */
    suspend fun combineSyncCode(shown: SyncCodePreview): SyncCodePreview? {
        val caller = currentCoroutineContext()
        // The cloud write cannot be undone, so the rest completes even when the caller goes away.
        return scope.async {
            updateState { it.copy(favoritesCombining = true) }
            try {
                val changed = combineAndConnect(shown)
                // With no caller left to ask again, the user learns that nothing was synced.
                if (changed != null && !caller.isActive) combineFailed() else changed
            } finally {
                updateState { it.copy(favoritesCombining = false) }
            }
        }.await()
    }

    private suspend fun combineAndConnect(shown: SyncCodePreview): SyncCodePreview? {
        val snapshot = currentSyncSnapshot(requireCode = false)
        val preview = previewSyncCode(shown.code)
        if (snapshot == null || preview == null || !isSnapshotCurrent(snapshot)) return combineFailed()
        if (preview.droppedByCombine > shown.droppedByCombine) return preview
        val combined = preview.cloud + preview.localOnly.take(preview.room)
        val confirmed = try {
            val response =
                serverGateway.updateFavoritesSync(preview.baseUrl, preview.code, combined, preview.maxFavorites)
            normalizeFavorites(response.favorites).ifEmpty { normalizeFavorites(combined) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return combineFailed()
        }
        // A code that became active during the write stays.
        if (!isSnapshotCurrent(snapshot)) return combineFailed()
        adoptSyncCode(preview.baseUrl, preview.code, confirmed, preview.local)
        return null
    }

    private suspend fun combineFailed(): SyncCodePreview? {
        showToast(UiText.Res(R.string.favorites_sync_failed))
        return null
    }

    /** Forgets the code on this device only; the local list and the cloud copy stay. */
    fun stopFavoritesSync() {
        resetRuntimeState()
        syncBase = null
        updateState { it.copy(favoritesSyncCode = null) }
        scope.launch { preferences.setFavoritesSyncCode(null) }
    }

    // The code and its base change in one step, so no sync runs with the new code and an old base.
    private fun adoptSyncCode(
        baseUrl: String,
        code: String,
        confirmed: List<FavoriteTrack>,
        localAtRequest: List<FavoriteTrack>
    ) {
        updateState { it.copy(favoritesSyncCode = code) }
        val editsWaiting = acceptWithLateEdits(baseUrl, code, confirmed, localAtRequest)
        scope.launch { preferences.setFavoritesSyncCode(code) }
        if (editsWaiting) requestSync()
    }

    fun updateFavorites(
        favorites: List<FavoriteTrack>,
        sync: Boolean = true,
        fromListenToggle: Boolean = false
    ) {
        val previous = getState().favorites
        // A list over the limit is not cut by an edit: the limit can be a default, and a cut is sent as removals.
        val normalized = normalizeFavorites(favorites, maxOf(sanitizeMaxFavorites(getState().maxFavorites), previous.size))
        updateState { it.copy(favorites = normalized) }
        scope.launch {
            preferences.setFavorites(normalized)
        }
        if (sync && normalized != previous) requestSync(fromListenToggle = fromListenToggle)
    }

    fun maybeHydrateFavoritesFromSync() {
        val code = currentSyncSnapshot(requireCode = true)?.code ?: return
        if (syncedFor != code && syncJob?.isActive != true) requestSync()
    }

    // Every trigger runs the same sync, one at a time; a trigger during a run asks for one more run.
    private fun requestSync(manual: Boolean = false, fromListenToggle: Boolean = false) {
        if (!storedLoaded || !getState().allowFavoritesSync) return
        currentSyncSnapshot(requireCode = true) ?: return
        manualSync = manualSync || manual
        updateState {
            it.copy(
                favoritesSyncLoading = it.favoritesSyncLoading || manual,
                listenFavoriteToggleInFlight = it.listenFavoriteToggleInFlight || fromListenToggle
            )
        }
        syncAgain = true
        if (syncJob?.isActive == true) return
        val generation = runtimeGeneration
        syncJob = scope.launch {
            try {
                // A trigger that arrives while the message shows starts one more run.
                while (syncAgain) {
                    var synced: Boolean? = true
                    while (syncAgain && synced == true) {
                        syncAgain = false
                        synced = currentSyncSnapshot(requireCode = true)?.let { syncOnce(it) }
                    }
                    // After a failure, only a new trigger runs again; a changed sync code keeps a waiting one.
                    if (synced == false) syncAgain = false
                    val manual = manualSync
                    manualSync = false
                    val failureVisible = manual || !serverGateway.reachability.state.value.offline
                    when {
                        synced == true && manual -> showToast(UiText.Res(R.string.favorites_refreshed))
                        synced == false && failureVisible -> showToast(UiText.Res(R.string.favorites_sync_failed))
                    }
                }
            } finally {
                if (generation == runtimeGeneration) {
                    manualSync = false
                    updateState { it.copy(favoritesSyncLoading = false, listenFavoriteToggleInFlight = false) }
                }
            }
        }
    }

    // True on success, false on a failed request, null when the server or sync code changed meanwhile.
    private suspend fun syncOnce(snapshot: SyncSnapshot): Boolean? {
        val code = snapshot.code ?: return null
        return try {
            val server = normalizeFavorites(serverGateway.fetchFavoritesSync(snapshot.baseUrl, code))
            if (!isSnapshotCurrent(snapshot)) return null
            val local = getState().favorites
            val base = syncBase?.takeIf { it.server == normalizedBaseUrlForComparison(snapshot.baseUrl) && it.code == code }
            val push = favoritesToPush(base?.favorites, local, server)?.let { normalizeFavorites(it) }
            val confirmed = if (push == null) {
                server
            } else {
                val response = serverGateway.updateFavoritesSync(snapshot.baseUrl, code, push, getState().maxFavorites)
                if (!isSnapshotCurrent(snapshot)) return null
                normalizeFavorites(response.favorites).ifEmpty { push }
            }
            syncAgain = acceptWithLateEdits(snapshot.baseUrl, code, confirmed, local) || syncAgain
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IOException) {
            // An error answer waits for a new trigger; a request that did not reach the server runs again.
            syncedFor = code.takeIf { serverReachedBy(error) == true }
            false
        } catch (_: Exception) {
            syncedFor = code
            false
        }
    }

    // The one place a server list is taken. An edit made while the requests ran stays in the local list;
    // true when one waits for the next run.
    private fun acceptWithLateEdits(
        baseUrl: String,
        code: String,
        confirmed: List<FavoriteTrack>,
        localAtRequest: List<FavoriteTrack>
    ): Boolean {
        val late = computeFavoritesDelta(localAtRequest, getState().favorites)
        // Additions come last in the merge, so a cut before the sort never drops a confirmed favorite.
        val merged = mergeFavoritesDelta(confirmed, late).take(sanitizeMaxFavorites(getState().maxFavorites))
        val local = normalizeFavorites(merged)
        val base = FavoritesSyncBase(normalizedBaseUrlForComparison(baseUrl), code, confirmed)
        syncBase = base
        syncedFor = code
        updateState { it.copy(favorites = local) }
        scope.launch { preferences.setFavorites(local, base) }
        return !late.isNoop()
    }

    fun normalizeFavorites(
        items: List<FavoriteTrack>,
        maxFavorites: Int = sanitizeMaxFavorites(getState().maxFavorites)
    ): List<FavoriteTrack> = sortedJobFavorites(items).take(sanitizeMaxFavorites(maxFavorites))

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

    private data class SyncSnapshot(
        val generation: Long,
        val baseUrl: String,
        val code: String?
    )
}

/** A sync code's cloud list beside this device's favorites, both as of the lookup. */
data class SyncCodePreview(
    val baseUrl: String,
    val code: String,
    val cloud: List<FavoriteTrack>,
    val local: List<FavoriteTrack>,
    val maxFavorites: Int
) {
    val localOnly: List<FavoriteTrack> = local.filterNot { item -> cloud.any { it.jobId == item.jobId } }

    /** How many favorites the cloud list can still take. */
    val room: Int = (maxFavorites - cloud.size).coerceAtLeast(0)

    /** How many favorites a combine removes from this device. */
    val droppedByCombine: Int = (localOnly.size - room).coerceAtLeast(0)
}

/** One favorite per job id, by title then artist; entries without a job id are dropped. */
internal fun sortedJobFavorites(items: List<FavoriteTrack>): List<FavoriteTrack> =
    items.mapNotNull { item -> canonicalJobId(item.jobId)?.let { item.copy(jobId = it) } }
        .distinctBy { it.jobId }
        .sortedWith(
            compareBy<FavoriteTrack, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.artist }
        )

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

/** The list to write to the server, or null when this device has no change the server lacks. */
internal fun favoritesToPush(
    base: List<FavoriteTrack>?,
    local: List<FavoriteTrack>,
    server: List<FavoriteTrack>
): List<FavoriteTrack>? {
    val delta = computeFavoritesDelta(base ?: return null, local)
    return mergeFavoritesDelta(server, delta).takeIf { !delta.isNoop() && it != server }
}

/** What this device changed since [previous], expressed against the ids the server holds. */
internal fun computeFavoritesDelta(
    previous: List<FavoriteTrack>,
    next: List<FavoriteTrack>
): FavoritesDelta {
    val prevMap = previous.associateBy { it.jobId }
    val nextMap = next.associateBy { it.jobId }
    val added = next.filter { !prevMap.containsKey(it.jobId) }
    val removedIds = prevMap.keys.filterNot { nextMap.containsKey(it) }.toSet()
    val updated = next.filter { item ->
        val previousItem = prevMap[item.jobId]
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
    val updatedByKey = delta.updated.associateBy { it.jobId }
    val kept = serverFavorites.mapNotNull { favorite ->
        when (favorite.jobId) {
            in delta.removedIds -> null
            else -> updatedByKey[favorite.jobId] ?: favorite
        }
    }
    val keptKeys = kept.map { it.jobId }.toSet()
    // An edit naming a favorite the server no longer holds still describes one this device has, so
    // it is carried across rather than dropped, which would delete it here on the response.
    val restored = delta.updated.filterNot { it.jobId in keptKeys }
    return kept + restored + delta.added.filterNot { it.jobId in keptKeys }
}
