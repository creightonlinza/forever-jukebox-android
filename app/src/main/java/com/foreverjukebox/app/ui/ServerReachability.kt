package com.foreverjukebox.app.ui

import com.foreverjukebox.app.data.HttpStatusException
import com.foreverjukebox.app.data.NonJsonResponseException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

data class ServerReachabilityState(
    val hasNetwork: Boolean = true,
    // Null until the current server answers or a read to it fails at the transport level.
    val serverResponded: Boolean? = null,
    // The server that serverResponded describes, as normalizedBaseUrlForComparison gives it.
    val server: String? = null
) {
    val offline: Boolean get() = !hasNetwork || serverResponded == false
}

class ServerReachability {
    private val mutableState = MutableStateFlow(ServerReachabilityState())
    val state: StateFlow<ServerReachabilityState> = mutableState.asStateFlow()

    private val mutableNetworkReturned =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    // Emits when a network arrives while offline, so the collector can run one probe.
    val networkReturned: SharedFlow<Unit> = mutableNetworkReturned.asSharedFlow()

    fun onNetworkChanged(available: Boolean) {
        val previous = mutableState.getAndUpdate { it.copy(hasNetwork = available) }
        if (available && previous.offline) mutableNetworkReturned.tryEmit(Unit)
    }

    // A result for any server other than the current one is dropped.
    fun onServerResult(baseUrl: String, responded: Boolean) = mutableState.update {
        if (it.server == normalizedBaseUrlForComparison(baseUrl)) it.copy(serverResponded = responded) else it
    }

    fun onServerChanged(baseUrl: String) = mutableState.update {
        val server = normalizedBaseUrlForComparison(baseUrl)
        if (it.server == server) it else it.copy(server = server, serverResponded = null)
    }
}

// Probes once per interval while the network is up and the server did not answer; runs until cancelled.
internal suspend fun ServerReachability.probeWhileServerDown(intervalMs: Long, probe: () -> Unit) {
    state.collectLatest { current ->
        while (current.hasNetwork && current.serverResponded == false) {
            delay(intervalMs)
            probe()
        }
    }
}

// Null when the failure says nothing about the server, such as a JSON answer that does not decode.
internal fun serverReachedBy(error: Throwable): Boolean? = when (error) {
    is HttpStatusException -> true
    is UnknownHostException, is SocketException, is SocketTimeoutException, is SSLException,
    is NonJsonResponseException -> false
    else -> null
}
