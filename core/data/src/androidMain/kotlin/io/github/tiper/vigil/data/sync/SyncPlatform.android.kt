package io.github.tiper.vigil.data.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.deviceName
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncAdvert
import io.github.tiper.vigil.sync.SyncDiscovery
import io.github.tiper.vigil.sync.SyncService
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal actual fun syncDiscovery(context: PlatformContext): SyncDiscovery = NsdSyncDiscovery(context.applicationContext)

internal actual val secureRandom = SecureRandom { count -> ByteArray(count).also { java.security.SecureRandom().nextBytes(it) } }

actual fun deviceName(context: PlatformContext): String = deviceName(
    given = Settings.Global.getString(context.contentResolver, "device_name"),
    bluetooth = try {
        Settings.Secure.getString(context.contentResolver, "bluetooth_name")
    } catch (_: SecurityException) {
        null // Android 12L and newer keep it from apps that target them.
    },
    model = Build.MODEL,
)

/** What a resolve came back with, where not coming back at all has to be told apart from "no service". */
private class Answer(val service: SyncService?)

/** DNS-SD through Android's own service, which keeps the multicast socket for every app. */
private class NsdSyncDiscovery(context: Context) : SyncDiscovery {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager

    override suspend fun advertise(adverts: Flow<SyncAdvert>) = adverts.collectLatest { advert ->
        val info = NsdServiceInfo().apply {
            serviceName = advert.device.id
            serviceType = SyncDiscovery.SERVICE_TYPE
            port = advert.port
            advert.txt().forEach { (key, value) -> setAttribute(key, value) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            awaitCancellation()
        } finally {
            runCatching { nsd.unregisterService(listener) }
        }
    }

    override fun browse(): Flow<List<SyncService>> = callbackFlow {
        val services = LinkedHashMap<String, SyncService>()
        // Android resolves one service at a time, so what's found or lost queues up here.
        val events = Channel<Pair<NsdServiceInfo, Boolean>>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                events.trySend(info to true)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                events.trySend(info to false)
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, error: Int) {
                close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, error: Int) = Unit
        }
        val found = LinkedHashMap<String, NsdServiceInfo>()
        // Android only resolves a service when it first appears, so a device that starts or stops
        // waiting to pair (a TXT change) would go unnoticed: resolve the known ones again now and then.
        val refresh = Channel<Unit>(Channel.CONFLATED)
        launch {
            while (true) {
                delay(REFRESH)
                refresh.send(Unit)
            }
        }
        launch {
            while (true) {
                val batch = select {
                    events.onReceive { (info, present) ->
                        if (present) found[info.serviceName] = info else found.remove(info.serviceName)
                        listOf(info to present)
                    }
                    refresh.onReceive { found.values.map { it to true } }
                }
                for ((info, present) in batch) {
                    val service = if (present) resolve(info) else null
                    if (present && service == null) continue
                    val changed = if (service == null) {
                        services.remove(info.serviceName) != null
                    } else {
                        // Last in the list, as the one heard from most recently.
                        (services.remove(info.serviceName) != service).also { services[info.serviceName] = service }
                    }
                    if (changed) send(services.values.toList())
                }
            }
        }
        send(emptyList())
        nsd.discoverServices(SyncDiscovery.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    private companion object {
        val REFRESH = 5.seconds

        /** Long enough for a device that is there, short enough that one that isn't doesn't stop the rest. */
        val RESOLVE = 10.seconds

        const val DIAGNOSTICS = "sync"
    }

    /**
     * Android answers a resolve when it feels like it, and for a device that has just left the
     * network it may never answer at all: it neither resolves nor fails. Since it resolves one
     * service at a time, waiting for ever on one would leave every device found afterwards
     * unresolved for as long as the app runs — discovery looks alive and finds nobody. So give up
     * on one that goes quiet and carry on with the rest.
     */
    @Suppress("DEPRECATION") // resolveService is the only way before Android 14
    private suspend fun resolve(found: NsdServiceInfo): SyncService? {
        // Told apart from an answer of "no service" so the one that never comes can be noted.
        val answer = withTimeoutOrNull(RESOLVE) {
            suspendCancellableCoroutine { continuation ->
                val listener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, error: Int) = continuation.resume(Answer(null))

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val attributes = info.attributes.mapValues { (_, value) -> value?.decodeToString().orEmpty() }
                        val advert = SyncAdvert.fromTxt(attributes, info.port)
                        val host = info.host?.takeIf { it is Inet4Address }?.hostAddress ?: info.host?.hostAddress
                        continuation.resume(Answer(if (advert == null || host == null) null else SyncService(advert, host)))
                    }
                }
                // It throws when its listener is already busy, which would end discovery for good.
                runCatching { nsd.resolveService(found, listener) }.onFailure { continuation.resume(Answer(null)) }
            }
        }
        // Worth noting: before this was timed out it stopped discovery for good, and said nothing.
        if (answer == null) Diagnostics.note(DIAGNOSTICS, "no answer resolving ${found.serviceName}, carrying on")
        return answer?.service
    }
}
