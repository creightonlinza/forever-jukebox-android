package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.HttpStatusException
import com.foreverjukebox.app.data.NonJsonResponseException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerReachabilityTest {

    @Test
    fun onlyTransportFailuresAndNonJsonAnswersMeanTheServerWasNotReached() {
        val notReached = listOf(
            UnknownHostException(), ConnectException(), NoRouteToHostException(), SocketTimeoutException(),
            SocketException(), SSLException("handshake"), NonJsonResponseException()
        )
        notReached.forEach { assertEquals(it.javaClass.simpleName, false, serverReachedBy(it)) }
        assertEquals(true, serverReachedBy(HttpStatusException(503)))
        listOf(IOException("No space left on device"), SerializationException("wrong type"), CancellationException())
            .forEach { assertNull(it.javaClass.simpleName, serverReachedBy(it)) }
    }

    @Test
    fun probesAtTheIntervalOnlyWhileTheNetworkIsUpAndTheServerDidNotAnswer() = runTest {
        val reachability = ServerReachability()
        reachability.onServerChanged("https://a.example")
        var probes = 0
        backgroundScope.launch { reachability.probeWhileServerDown(intervalMs = 1_000) { probes += 1 } }

        advanceTimeBy(5_000)
        assertEquals(0, probes)

        reachability.onServerResult("https://a.example", false)
        advanceTimeBy(3_500)
        assertEquals(3, probes)

        reachability.onNetworkChanged(false)
        advanceTimeBy(3_000)
        assertEquals(3, probes)

        reachability.onNetworkChanged(true)
        reachability.onServerResult("https://a.example", true)
        advanceTimeBy(3_000)
        assertEquals(3, probes)
    }

    @Test
    fun resultsForAnotherServerAreDropped() {
        val reachability = ServerReachability()
        reachability.onServerChanged("https://a.example")
        reachability.onServerResult("https://a.example/", false)
        assertEquals(false, reachability.state.value.serverResponded)
        reachability.onServerChanged("https://b.example")

        reachability.onServerResult("https://a.example", false)
        assertNull(reachability.state.value.serverResponded)

        reachability.onServerResult("https://b.example", true)
        assertEquals(true, reachability.state.value.serverResponded)
        reachability.onServerChanged(" https://B.example/ ")
        assertEquals(true, reachability.state.value.serverResponded)
    }
}
