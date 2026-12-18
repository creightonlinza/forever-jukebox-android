package com.foreverjukebox.app.data

import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteTokenStoreTest {

    private var nowMs = 1_000_000_000L
    private var saved: Map<String, SavedDeleteToken> = emptyMap()

    private fun store() = DeleteTokenStore(load = { saved }, save = { saved = it }, now = { nowMs })

    @Test
    fun savedTokenSurvivesANewStoreUntilItsMaxAge() = runTest {
        store().put("job_a", "token-a")
        nowMs += DELETE_TOKEN_MAX_AGE_MS

        assertEquals("token-a", store().tokenFor("job_a"))
    }

    @Test
    fun expiredTokenIsDroppedAndPruned() = runTest {
        store().put("job_a", "token-a")
        nowMs += DELETE_TOKEN_MAX_AGE_MS + 1

        val next = store()
        next.prune()

        assertNull(next.tokenFor("job_a"))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun clockSetBackwardsKeepsTheToken() = runTest {
        store().put("job_a", "token-a")
        nowMs -= 60_000L

        val next = store()
        next.prune()

        assertEquals("token-a", next.tokenFor("job_a"))
        assertEquals(setOf("job_a"), saved.keys)
    }

    @Test
    fun removeForgetsTheToken() = runTest {
        val store = store()
        store.put("job_a", "token-a")
        store.put("job_b", "token-b")

        store.remove("job_a")

        assertNull(store.tokenFor("job_a"))
        assertEquals(setOf("job_b"), saved.keys)
    }

    @Test
    fun hasTokenIsFalseUntilTheSavedTokensAreRead() = runTest {
        store().put("job_a", "token-a")
        val next = store()

        assertFalse(next.hasToken("job_a"))
        next.prune()
        assertTrue(next.hasToken("job_a"))
        assertFalse(next.hasToken("job_b"))
    }

    @Test
    fun failedReadDoesNotOverwriteStoredTokensAndIsRetried() = runTest {
        saved = mapOf("job_old" to SavedDeleteToken("token-old", nowMs))
        var failRead = true
        var saves = 0
        val store = DeleteTokenStore(
            load = { if (failRead) throw IOException("read failed") else saved },
            save = { saves += 1; saved = it },
            now = { nowMs }
        )

        store.put("job_new", "token-new")
        assertEquals(0, saves)
        assertEquals(setOf("job_old"), saved.keys)
        assertEquals("token-new", store.tokenFor("job_new"))

        failRead = false
        store.prune()
        assertEquals(setOf("job_old", "job_new"), saved.keys)
        assertEquals("token-old", store.tokenFor("job_old"))
    }

    @Test
    fun failedSaveKeepsTheTokenInMemory() = runTest {
        val store = DeleteTokenStore(
            load = { emptyMap() },
            save = { throw IOException("write failed") },
            now = { nowMs }
        )

        store.put("job_a", "token-a")

        assertEquals("token-a", store.tokenFor("job_a"))
        assertTrue(store.hasToken("job_a"))
    }

    @Test
    fun encodedTokensRoundTripAndMalformedInputIsEmpty() {
        val tokens = mapOf("job_a" to SavedDeleteToken("token-a", 42L))

        assertEquals(tokens, decodeDeleteTokens(encodeDeleteTokens(tokens)))
        assertTrue(decodeDeleteTokens("not json").isEmpty())
        assertTrue(decodeDeleteTokens(null).isEmpty())
    }
}
