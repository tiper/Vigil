package io.github.tiper.vigil.data.onvif

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.sync.DnsSdService
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal actual fun serviceFinder(context: PlatformContext): ServiceFinder = NsdServiceFinder(context.applicationContext)

/** Android's NSD, which phones running as cameras answer. */
private class NsdServiceFinder(context: Context) : ServiceFinder {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager

    override suspend fun find(type: String, timeout: Duration): List<DnsSdService> {
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                found.trySend(info)
            }

            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, error: Int) {
                found.close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, error: Int) = Unit
        }
        if (runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.isFailure) return emptyList()
        val services = LinkedHashMap<String, DnsSdService>()
        try {
            // Android resolves one at a time, each as it's found, until the time is up.
            withTimeoutOrNull(timeout) {
                for (info in found) resolve(info)?.let { services[info.serviceName] = it }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        return services.values.toList()
    }

    /** Gives up on one that doesn't answer, as Android may never say, so the rest still resolve. */
    @Suppress("DEPRECATION") // resolveService is the only way before Android 14
    private suspend fun resolve(found: NsdServiceInfo): DnsSdService? = withTimeoutOrNull(RESOLVE) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = continuation.resume(null)

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.takeIf { it is Inet4Address }?.hostAddress ?: info.host?.hostAddress
                    continuation.resume(host?.let { DnsSdService(info.serviceName, it, info.port) })
                }
            }
            runCatching { nsd.resolveService(found, listener) }.onFailure { continuation.resume(null) }
        }
    }

    private companion object {
        val RESOLVE = 2.seconds
    }
}
