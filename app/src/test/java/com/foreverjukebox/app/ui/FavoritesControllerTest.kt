package com.foreverjukebox.app.ui

import com.foreverjukebox.app.R
import com.foreverjukebox.app.data.DeleteTokenStore
import com.foreverjukebox.app.data.FavoriteTrack
import com.foreverjukebox.app.data.FavoritesStore
import com.foreverjukebox.app.data.FavoritesSyncBase
import com.foreverjukebox.app.data.decodeFavorites
import com.foreverjukebox.app.data.tolerantJson
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesControllerTest {

    @Test
    fun aLookupChangesNothingAndReportsWhatTheCloudLacks() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A, B), cloud = listOf(B, C))

        val preview = setup.controller.previewSyncCode(" $CODE ".uppercase())

        assertEquals(CODE, preview?.code)
        assertEquals(listOf(A), preview?.localOnly)
        assertEquals(listOf(A, B), setup.state.favorites)
        assertNull(setup.state.favoritesSyncCode)
        assertNull(setup.store.code.value)
    }

    @Test
    fun aFailedLookupHasNoPreview() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = null)

        assertNull(setup.controller.previewSyncCode(CODE))
        assertEquals(listOf(A), setup.state.favorites)
    }

    @Test
    fun theCloudListOnlyReplacesTheLocalListWithoutAWrite() = runTest(UnconfinedTestDispatcher()) {
        val cloudB = B.copy(tuningParams = "thresh=45")
        val setup = Setup(this, local = listOf(A, B), cloud = listOf(cloudB, C))

        setup.controller.connectSyncCode(setup.preview())
        advanceUntilIdle()

        assertEquals(listOf(cloudB, C), setup.state.favorites)
        assertEquals(listOf(cloudB, C), setup.store.favorites)
        assertEquals(CODE, setup.state.favoritesSyncCode)
        assertEquals(CODE, setup.store.code.value)
        assertTrue(setup.gateway.writes.isEmpty())
    }

    @Test
    fun aFavoriteAddedAfterTheLookupIsKeptAndSent() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B))
        val preview = setup.preview()

        setup.controller.updateFavorites(setup.state.favorites + C)
        setup.controller.connectSyncCode(preview)
        advanceUntilIdle()

        assertEquals(listOf(B, C), setup.state.favorites)
        assertEquals(listOf(B, C), setup.gateway.cloud)
    }

    @Test
    fun aLateFavoriteNeverPushesOutACloudFavorite() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = emptyList(), cloud = listOf(B, C), maxFavorites = 2)
        val preview = setup.preview()

        setup.controller.updateFavorites(listOf(A))
        setup.controller.connectSyncCode(preview)
        advanceUntilIdle()

        assertEquals(listOf(B, C), setup.state.favorites)
        assertEquals(listOf(B, C), setup.gateway.cloud)
    }

    @Test
    fun combineAddsOnlyWhatTheCloudLacksAndKeepsTheCloudVersion() = runTest(UnconfinedTestDispatcher()) {
        val cloudB = B.copy(tuningParams = "thresh=45")
        val setup = Setup(this, local = listOf(A, B), cloud = listOf(cloudB, C))

        val result = setup.controller.combineSyncCode(setup.preview())
        advanceUntilIdle()

        assertNull(result)
        assertEquals(listOf(A, cloudB, C), setup.state.favorites)
        assertEquals(setOf(A, cloudB, C), setup.gateway.cloud?.toSet())
        assertEquals(CODE, setup.store.code.value)
        assertEquals(1, setup.gateway.writes.size)
    }

    @Test
    fun combineFillsTheRoomAndKeepsEveryCloudFavorite() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A, B), cloud = listOf(C, D), maxFavorites = 3)
        val preview = setup.preview()

        assertEquals(1, preview.room)
        assertEquals(1, preview.droppedByCombine)
        setup.controller.combineSyncCode(preview)

        assertEquals(listOf(A, C, D), setup.state.favorites)
    }

    @Test
    fun combineAsksAgainWhenMoreWouldBeDroppedThanShown() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B), maxFavorites = 2)
        val shown = setup.preview()
        setup.gateway.cloud = listOf(B, C)

        val result = setup.controller.combineSyncCode(shown)

        assertEquals(1, result?.droppedByCombine)
        assertEquals(0, result?.room)
        assertEquals(listOf(A), setup.state.favorites)
        assertNull(setup.state.favoritesSyncCode)
        assertTrue(setup.gateway.writes.isEmpty())
    }

    @Test
    fun aFailedCombineChangesNothingOnTheDevice() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B))
        val shown = setup.preview()
        setup.gateway.failWrites = true

        assertNull(setup.controller.combineSyncCode(shown))
        assertEquals(listOf<UiText>(UiText.Res(R.string.favorites_sync_failed)), setup.toasts)
        assertEquals(listOf(A), setup.state.favorites)
        assertNull(setup.state.favoritesSyncCode)
        assertNull(setup.store.code.value)
    }

    @Test
    fun aCombineConnectsWhenItsCallerGoesAway() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B))
        val shown = setup.preview()
        val gate = CompletableDeferred<Unit>().also { setup.gateway.writeGate = it }

        val caller = launch { setup.controller.combineSyncCode(shown) }
        caller.cancel()
        assertTrue(setup.state.favoritesCombining)
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(setup.state.favoritesCombining)
        assertEquals(listOf(A, B), setup.state.favorites)
        assertEquals(CODE, setup.store.code.value)
    }

    @Test
    fun aCombineThatCannotAskAgainSaysItFailed() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B), maxFavorites = 2)
        val shown = setup.preview()
        setup.gateway.cloud = listOf(B, C)
        val gate = CompletableDeferred<Unit>().also { setup.gateway.readGate = it }

        val caller = launch { setup.controller.combineSyncCode(shown) }
        caller.cancel()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf<UiText>(UiText.Res(R.string.favorites_sync_failed)), setup.toasts)
        assertEquals(listOf(A), setup.state.favorites)
        assertTrue(setup.gateway.writes.isEmpty())
    }

    @Test
    fun aCodeConnectedWhileACombineRunsStays() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A, B), cloud = listOf(B, C))
        val shown = setup.preview()
        val gate = CompletableDeferred<Unit>().also { setup.gateway.writeGate = it }

        val combine = async { setup.controller.combineSyncCode(shown) }
        setup.controller.connectSyncCode(shown.copy(code = "other-sync-code", cloud = listOf(D)))
        gate.complete(Unit)
        combine.await()
        advanceUntilIdle()

        assertEquals("other-sync-code", setup.state.favoritesSyncCode)
        assertEquals(listOf(D), setup.state.favorites)
        assertEquals(listOf(listOf(B, C, A)), setup.gateway.writes)
    }

    @Test
    fun aFavoriteAddedWhileACombineRunsIsKeptAndSent() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B))
        val shown = setup.preview()
        val gate = CompletableDeferred<Unit>().also { setup.gateway.writeGate = it }

        val combine = async { setup.controller.combineSyncCode(shown) }
        setup.controller.updateFavorites(setup.state.favorites + C)
        gate.complete(Unit)
        combine.await()
        advanceUntilIdle()

        assertEquals(listOf(A, B, C), setup.state.favorites)
        assertEquals(setOf(A, B, C), setup.gateway.cloud?.toSet())
    }

    @Test
    fun stoppingKeepsTheLocalListAndTheCloudCopy() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(A))
        setup.controller.connectSyncCode(setup.preview())

        setup.controller.stopFavoritesSync()
        setup.controller.updateFavorites(listOf(A, B))
        advanceUntilIdle()

        assertEquals(listOf(A, B), setup.state.favorites)
        assertNull(setup.state.favoritesSyncCode)
        assertNull(setup.store.code.value)
        assertNull(setup.store.syncBase)
        assertEquals(listOf(A), setup.gateway.cloud)
    }

    @Test
    fun aReplyThatArrivesAfterStoppingIsDropped() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(A))
        setup.controller.connectSyncCode(setup.preview())
        val gate = CompletableDeferred<Unit>().also { setup.gateway.readGate = it }
        setup.gateway.cloud = listOf(D)
        setup.controller.refreshFavoritesFromSync()

        setup.controller.stopFavoritesSync()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(A), setup.state.favorites)
        assertEquals(false, setup.state.favoritesSyncLoading)
    }

    @Test
    fun theSameCodeEnteredAgainDoesNotReplayOldChanges() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A, B), cloud = listOf(A, B))
        setup.controller.connectSyncCode(setup.preview())
        setup.controller.stopFavoritesSync()
        setup.controller.updateFavorites(listOf(A))

        setup.controller.connectSyncCode(setup.preview())
        advanceUntilIdle()

        assertEquals(listOf(A, B), setup.state.favorites)
        assertEquals(listOf(A, B), setup.gateway.cloud)
        assertTrue(setup.gateway.writes.isEmpty())
    }

    @Test
    fun listsStoredWithUniqueSongIdSendOnlyTheRealChange() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = emptyList(), cloud = listOf(A, B, C))
        val storedList = listOf(A, B).storedWithUniqueSongId()
        val storedBase = listOf(A, B, C).storedWithUniqueSongId()
        val base = """{"server":"https://jukebox.example","code":"$CODE","favorites":$storedBase}"""

        setup.controller.onStored(
            decodeFavorites(storedList),
            tolerantJson().decodeFromString(FavoritesSyncBase.serializer(), base)
        )
        setup.store.code.value = CODE
        advanceUntilIdle()

        assertEquals(listOf(listOf(A, B)), setup.gateway.writes)
        assertEquals(listOf(A, B), setup.state.favorites)
    }

    private fun List<FavoriteTrack>.storedWithUniqueSongId() = joinToString(",", "[", "]") {
        """{"uniqueSongId":"${it.jobId}","title":"${it.title}","artist":"${it.artist}","sourceType":"youtube"}"""
    }

    @Test
    fun aCodeEnteredWhileOneIsCreatedStays() = runTest(UnconfinedTestDispatcher()) {
        val setup = Setup(this, local = listOf(A), cloud = listOf(B))
        val gate = CompletableDeferred<Unit>().also { setup.gateway.createGate = it }
        setup.controller.createFavoritesSyncCode()

        setup.controller.connectSyncCode(setup.preview())
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(CODE, setup.state.favoritesSyncCode)
        assertEquals(listOf(B), setup.state.favorites)
    }

    // The state, store and code collector of the view model, without Android.
    private class Setup(
        scope: TestScope,
        local: List<FavoriteTrack>,
        cloud: List<FavoriteTrack>?,
        maxFavorites: Int = 150
    ) {
        var state = UiState(baseUrl = "https://jukebox.example", allowFavoritesSync = true, maxFavorites = maxFavorites)
        val toasts = mutableListOf<UiText>()
        val store = FakeStore()
        val gateway = FakeGateway(cloud)
        val controller = FavoritesController(
            scope = scope.backgroundScope,
            serverGateway = gateway,
            preferences = store,
            getState = { state },
            updateState = { state = it(state) },
            showToast = { toasts += it }
        )

        init {
            controller.onStored(local, null)
            scope.backgroundScope.launch {
                store.code.collect { code ->
                    state = state.copy(favoritesSyncCode = code)
                    controller.maybeHydrateFavoritesFromSync()
                }
            }
        }

        suspend fun preview(): SyncCodePreview = checkNotNull(controller.previewSyncCode(CODE))
    }

    private class FakeStore : FavoritesStore {
        val code = MutableStateFlow<String?>(null)
        var favorites: List<FavoriteTrack>? = null
        var syncBase: FavoritesSyncBase? = null

        override suspend fun setFavorites(items: List<FavoriteTrack>, syncBase: FavoritesSyncBase?) {
            favorites = items
            if (syncBase != null) this.syncBase = syncBase
        }

        override suspend fun setFavoritesSyncCode(code: String?) {
            if (code == null) syncBase = null
            this.code.value = code
        }
    }

    private class FakeGateway(
        var cloud: List<FavoriteTrack>?
    ) : ServerGateway by createServerGateway(DeleteTokenStore()) {
        val writes = mutableListOf<List<FavoriteTrack>>()
        var failWrites = false
        var readGate: CompletableDeferred<Unit>? = null
        var writeGate: CompletableDeferred<Unit>? = null
        var createGate: CompletableDeferred<Unit>? = null

        override suspend fun fetchFavoritesSync(baseUrl: String, code: String): List<FavoriteTrack> {
            readGate?.await()
            return cloud ?: throw IOException("not found")
        }

        override suspend fun updateFavoritesSync(
            baseUrl: String,
            code: String,
            favorites: List<FavoriteTrack>,
            maxFavorites: Int
        ): FavoritesSyncResult {
            writeGate?.await()
            if (failWrites) throw IOException("write failed")
            writes += favorites
            cloud = favorites
            return FavoritesSyncResult(code, favorites)
        }

        override suspend fun createFavoritesSync(
            baseUrl: String,
            favorites: List<FavoriteTrack>,
            maxFavorites: Int
        ): FavoritesSyncResult {
            createGate?.await()
            return FavoritesSyncResult("new-made-code", favorites)
        }
    }

    private companion object {
        const val CODE = "alpha-beta-gamma"
        val A = favorite('a')
        val B = favorite('b')
        val C = favorite('c')
        val D = favorite('d')

        fun favorite(id: Char) =
            FavoriteTrack(jobId = id.toString().repeat(32), title = "Song $id", artist = "Artist")
    }
}
