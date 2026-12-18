package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.DeleteTokenStore
import com.foreverjukebox.app.data.HttpStatusException
import com.foreverjukebox.app.data.NonJsonResponseException
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * Verifies retry policy at the gateway boundary: idempotent remote reads are retried, while
 * mutations are not replayed after transient failures.
 */
class FullServerGatewayRetryTest {

    private lateinit var server: MockWebServer
    private lateinit var gateway: ServerGateway
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        baseUrl = server.url("/base/").toString()
        gateway = createServerGateway(DeleteTokenStore())
        gateway.reachability.onServerChanged(baseUrl)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun retriesTransientServerErrorThenSucceeds() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "items": [
                        {
                          "id": "sp1",
                          "name": "Around the World",
                          "artist": "Daft Punk",
                          "duration": 431.0
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val result = gateway.searchMusic(baseUrl = baseUrl, query = "daft punk")

        assertEquals(2, server.requestCount)
        assertEquals(1, result.size)
        assertEquals("sp1", result.first().id)
    }

    @Test
    fun doesNotRetryRateLimitedRead() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"detail": "Too many requests"}"""))

        try {
            gateway.searchMusic(baseUrl = baseUrl, query = "daft punk")
            fail("Expected HttpStatusException")
        } catch (expected: HttpStatusException) {
            assertEquals(429, expected.statusCode)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun doesNotRetryTransientServerErrorForMutation() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))

        try {
            gateway.postPlay(baseUrl = baseUrl, jobId = "job_123")
            fail("Expected HttpStatusException")
        } catch (expected: HttpStatusException) {
            assertEquals(503, expected.statusCode)
        }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun doesNotRetryTransientServerErrorForFavoritesSyncCreation() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))

        try {
            gateway.createFavoritesSync(
                baseUrl = baseUrl,
                favorites = emptyList(),
                maxFavorites = 150
            )
            fail("Expected HttpStatusException")
        } catch (expected: HttpStatusException) {
            assertEquals(503, expected.statusCode)
        }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun keepsFullRetrySequenceWhileNetworkIsPresent() = runTest {
        repeat(REMOTE_LOAD_RETRY_MAX_ATTEMPTS) { server.enqueue(MockResponse().setResponseCode(500)) }

        expectHttpStatus(500) { gateway.fetchTopSongs(baseUrl, limit = 10) }

        assertEquals(REMOTE_LOAD_RETRY_MAX_ATTEMPTS, server.requestCount)
        assertEquals(true, gateway.reachability.state.value.serverResponded)
        assertFalse(gateway.reachability.state.value.offline)
    }

    @Test
    fun makesOneAttemptWithoutNetwork() = runTest {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(503)) }
        gateway.reachability.onNetworkChanged(false)

        expectHttpStatus(503) { gateway.fetchTopSongs(baseUrl, limit = 10) }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun marksServerUnreachableAfterTransportFailures() = runTest {
        server.shutdown()

        try {
            gateway.getAppConfig(baseUrl)
            fail("Expected IOException")
        } catch (_: IOException) {
        }

        assertEquals(false, gateway.reachability.state.value.serverResponded)
        assertTrue(gateway.reachability.state.value.offline)
    }

    @Test
    fun aFailedWriteLeavesReachabilityAsItIs() = runTest {
        server.shutdown()

        runCatching { gateway.postPlay(baseUrl, "job") }

        assertNull(gateway.reachability.state.value.serverResponded)
    }

    @Test
    fun probeMakesOneRequestAndCountsAnErrorStatusAsAnswer() = runTest {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(500)) }
        gateway.reachability.onServerResult(baseUrl, false)

        gateway.probe(baseUrl)

        assertEquals(1, server.requestCount)
        assertEquals("/base/api/app-config", server.takeRequest().path)
        assertFalse(gateway.reachability.state.value.offline)
    }

    @Test
    fun probeCountsANonJsonAnswerAsNotReachedWithoutThrowing() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>Sign in to the Wi-Fi</html>"))

        gateway.probe(baseUrl)

        assertTrue(gateway.reachability.state.value.offline)
    }

    @Test
    fun readCountsANonJsonAnswerAsNotReached() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>Sign in to the Wi-Fi</html>"))

        try {
            gateway.fetchTopSongs(baseUrl, limit = 10)
            fail("Expected NonJsonResponseException")
        } catch (_: NonJsonResponseException) {
        }

        assertEquals(1, server.requestCount)
        assertTrue(gateway.reachability.state.value.offline)
    }

    @Test
    fun jsonThatDoesNotDecodeLeavesReachabilityAsItIs() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"items\": \"not a list\"}"))

        try {
            gateway.fetchTopSongs(baseUrl, limit = 10)
            fail("Expected SerializationException")
        } catch (_: SerializationException) {
        }

        assertNull(gateway.reachability.state.value.serverResponded)
    }

    @Test
    fun dropsAResultForAServerThatIsNoLongerCurrent() = runTest {
        server.shutdown()
        gateway.reachability.onServerChanged("https://other.example")

        gateway.probe(baseUrl)

        assertNull(gateway.reachability.state.value.serverResponded)
    }

    private suspend fun expectHttpStatus(statusCode: Int, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected HttpStatusException")
        } catch (expected: HttpStatusException) {
            assertEquals(statusCode, expected.statusCode)
        }
    }
}
