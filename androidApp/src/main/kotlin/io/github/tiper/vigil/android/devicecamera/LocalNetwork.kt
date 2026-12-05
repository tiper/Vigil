package io.github.tiper.vigil.android.devicecamera

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * This device's addresses on the local network: Wi-Fi and cable, never mobile data. Kept up to
 * date as it joins and leaves networks; empty while it's on none.
 */
internal fun Context.localAddresses(): Flow<List<InetAddress>> = callbackFlow {
    val connectivity = getSystemService(ConnectivityManager::class.java)
    val links = HashMap<Network, LinkProperties>()

    fun publish() {
        trySend(links.values.flatMap { it.linkAddresses }.map { it.address }.filterIsInstance<Inet4Address>())
    }
    // Android calls these one at a time.
    val callback = object : ConnectivityManager.NetworkCallback() {
        // Android 7 says which networks there are, but not their addresses until those change.
        override fun onAvailable(network: Network) {
            val properties = connectivity.getLinkProperties(network) ?: return
            links[network] = properties
            publish()
        }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            links[network] = properties
            publish()
        }

        override fun onLost(network: Network) {
            links -= network
            publish()
        }
    }
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        // A network without a way out to the internet is as good as any.
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
    trySend(emptyList())
    connectivity.registerNetworkCallback(request, callback)
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}.conflate()
