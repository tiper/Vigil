package io.github.tiper.vigil.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * Android's own word on the network apps use by default: a new one is a change, as when Wi-Fi
 * goes and mobile data takes over, or a VPN comes up over either. Losing it isn't: there's nothing
 * to connect on until the next.
 */
internal actual fun networkChanges(context: PlatformContext): NetworkChanges {
    val connectivity = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return NetworkChanges {
        callbackFlow {
            // Android names the network it's on as soon as this registers: that one is no change.
            var current: Network? = connectivity.activeNetwork
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (network != current) trySend(Unit)
                    current = network
                }

                override fun onLost(network: Network) {
                    if (network == current) current = null
                }
            }
            // Some builds turn it down, or an app holds too many: feeds still find out by themselves, only later.
            val registered = runCatching { connectivity.registerDefaultNetworkCallback(callback) }
                .onFailure { Diagnostics.note("network", "No word on network changes: ${it::class.simpleName}: ${it.message}") }
                .isSuccess
            if (!registered) close()
            awaitClose { if (registered) connectivity.unregisterNetworkCallback(callback) }
        }.conflate()
    }
}
