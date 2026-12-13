package io.github.tiper.vigil.android.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.domain.diagnostics.FeedJournal

/**
 * Notes in the feed journal each time the way this device reaches the network changes, by kind
 * alone: a feed that stalls as Wi-Fi gives way to mobile data, or as a VPN starts, says why.
 */
object NetworkKinds {
    fun follow(context: Context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                private var last: String? = null

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = changed(networkKinds(capabilities::hasTransport))

                override fun onLost(network: Network) = changed("none")

                // Capabilities change often without the kind changing, as the signal does.
                private fun changed(kinds: String) {
                    if (kinds == last) return
                    last = kinds
                    FeedJournal.shared.record(FeedEvent.NetworkChanged(kinds))
                }
            },
        )
    }
}

internal fun networkKinds(has: (Int) -> Boolean): String =
    KINDS.filter { (transport, _) -> has(transport) }.joinToString { it.second }.ifEmpty { "other" }

private val KINDS = listOf(
    NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi",
    NetworkCapabilities.TRANSPORT_ETHERNET to "Ethernet",
    NetworkCapabilities.TRANSPORT_CELLULAR to "mobile data",
    NetworkCapabilities.TRANSPORT_VPN to "VPN",
)
