@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncAdvert
import io.github.tiper.vigil.sync.SyncDiscovery
import io.github.tiper.vigil.sync.SyncService
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import platform.UIKit.UIDevice
import platform.darwin.NSObject

internal actual fun syncDiscovery(context: PlatformContext): SyncDiscovery = BonjourSyncDiscovery()

internal actual val secureRandom = SecureRandom { count ->
    ByteArray(count).also { bytes -> bytes.usePinned { SecRandomCopyBytes(kSecRandomDefault, count.toULong(), it.addressOf(0)) } }
}

internal actual fun deviceName(context: PlatformContext): String = UIDevice.currentDevice.name

private const val TYPE = "${SyncDiscovery.SERVICE_TYPE}."
private const val DOMAIN = "local."

/** DNS-SD through Bonjour, which is what iOS allows apps to use on the local network. */
private class BonjourSyncDiscovery : SyncDiscovery {
    override suspend fun advertise(adverts: Flow<SyncAdvert>) = withContext(Dispatchers.Main) {
        var published: NSNetService? = null
        try {
            adverts.collect { advert ->
                val service = published?.takeIf { it.port.toInt() == advert.port }
                    ?: NSNetService(DOMAIN, TYPE, advert.device.id, advert.port).also {
                        published?.stop()
                        published = it
                        it.publish()
                    }
                // A published service's TXT record changes in place, so nobody sees it come and go.
                service.setTXTRecordData(txtData(advert))
            }
            awaitCancellation()
        } finally {
            published?.stop()
        }
    }

    override fun browse(): Flow<List<SyncService>> = callbackFlow {
        val services = LinkedHashMap<String, SyncService>()
        val resolving = LinkedHashMap<String, NSNetService>()

        fun update(service: NSNetService) {
            val found = service.toSyncService()
            if (found == null) services.remove(service.name) else services[service.name] = found
            trySend(services.values.toList())
        }

        val resolver = object : NSObject(), NSNetServiceDelegateProtocol {
            override fun netServiceDidResolveAddress(sender: NSNetService) {
                update(sender)
                // Keeps the TXT record coming, so a device starting or stopping pairing shows.
                sender.startMonitoring()
            }

            override fun netService(sender: NSNetService, didUpdateTXTRecordData: NSData) = update(sender)
        }
        val browser = NSNetServiceBrowser()
        val delegate = object : NSObject(), NSNetServiceBrowserDelegateProtocol {
            @ObjCSignatureOverride
            override fun netServiceBrowser(browser: NSNetServiceBrowser, didFindService: NSNetService, moreComing: Boolean) {
                resolving[didFindService.name] = didFindService
                didFindService.delegate = resolver
                didFindService.resolveWithTimeout(10.0)
            }

            @ObjCSignatureOverride
            override fun netServiceBrowser(browser: NSNetServiceBrowser, didRemoveService: NSNetService, moreComing: Boolean) {
                resolving.remove(didRemoveService.name)?.stop()
                if (services.remove(didRemoveService.name) != null) trySend(services.values.toList())
            }
        }
        browser.delegate = delegate
        send(emptyList())
        browser.searchForServicesOfType(TYPE, DOMAIN)
        awaitClose {
            browser.stop()
            resolving.values.forEach { it.stop() }
            // The delegates are weak references; this keeps them alive until here.
            resolver.hashCode()
            delegate.hashCode()
        }
    }.flowOn(Dispatchers.Main)

    private fun txtData(advert: SyncAdvert): NSData? {
        val entries = advert.txt().mapValues { (_, value) -> NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding) }
        @Suppress("UNCHECKED_CAST")
        return NSNetService.dataFromTXTRecordDictionary(entries as Map<Any?, *>)
    }

    private fun NSNetService.toSyncService(): SyncService? {
        val txt = TXTRecordData()?.let { NSNetService.dictionaryFromTXTRecordData(it) }.orEmpty()
            .mapNotNull { (key, value) ->
                val text = (value as? NSData)?.let { NSString.create(it, NSUTF8StringEncoding)?.toString() }
                (key as? String)?.let { k -> text?.let { k to it } }
            }.toMap()
        val advert = SyncAdvert.fromTxt(txt, port.toInt()) ?: return null
        val host = addresses?.firstNotNullOfOrNull { (it as? NSData)?.ipv4() } ?: return null
        return SyncService(advert, host)
    }

    /** The IPv4 address in a `sockaddr_in`, if this is one. */
    private fun NSData.ipv4(): String? {
        if (length.toInt() < 8) return null
        val bytes = bytes?.reinterpret<kotlinx.cinterop.UByteVar>() ?: return null
        if (bytes[1].toInt() != 2) return null // sa_family: AF_INET
        return (4 until 8).joinToString(".") { bytes[it].toString() }
    }
}
