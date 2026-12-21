package io.github.tiper.vigil.data.onvif

import android.net.wifi.WifiManager
import io.github.tiper.vigil.data.PlatformContext

/** Wi-Fi's own lock, which counts its holders. A search that can't take it still looks, and may find less. */
internal actual fun multicastLock(context: PlatformContext): MulticastLock {
    val lock = context.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("vigil-discovery") ?: return MulticastLock.None
    return MulticastLock {
        runCatching { lock.acquire() }
        return@MulticastLock { runCatching { lock.release() } }
    }
}
