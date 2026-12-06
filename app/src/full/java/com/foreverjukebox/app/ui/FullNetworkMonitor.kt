package com.foreverjukebox.app.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper

private const val NETWORK_LOSS_GRACE_MS = 4_000L

// onBlockedStatusChanged is ignored: a network blocked for the app (doze) still counts as a network.
fun startNetworkMonitor(context: Context, reachability: ServerReachability): AutoCloseable {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    // activeNetwork is null for a blocked network too; the onAvailable that registration delivers corrects that.
    reachability.onNetworkChanged(connectivity.activeNetwork != null)
    val handler = Handler(Looper.getMainLooper())
    // A loss counts only after the grace time, so a short drop changes nothing the user sees.
    val reportLoss = Runnable { reachability.onNetworkChanged(false) }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handler.removeCallbacks(reportLoss)
            reachability.onNetworkChanged(true)
        }

        override fun onLost(network: Network) {
            handler.postDelayed(reportLoss, NETWORK_LOSS_GRACE_MS)
        }
    }
    // Callbacks run on the handler's thread, so they cannot interleave with reportLoss.
    connectivity.registerDefaultNetworkCallback(callback, handler)
    return AutoCloseable {
        handler.removeCallbacks(reportLoss)
        connectivity.unregisterNetworkCallback(callback)
    }
}
