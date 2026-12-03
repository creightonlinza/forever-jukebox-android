package com.foreverjukebox.app.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

// onBlockedStatusChanged is ignored: a network blocked for the app (doze) still counts as a network.
fun startNetworkMonitor(context: Context, reachability: ServerReachability): AutoCloseable {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    // activeNetwork is null for a blocked network too; the onAvailable that registration delivers corrects that.
    reachability.onNetworkChanged(connectivity.activeNetwork != null)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = reachability.onNetworkChanged(true)
        override fun onLost(network: Network) = reachability.onNetworkChanged(false)
    }
    connectivity.registerDefaultNetworkCallback(callback)
    return AutoCloseable { connectivity.unregisterNetworkCallback(callback) }
}
