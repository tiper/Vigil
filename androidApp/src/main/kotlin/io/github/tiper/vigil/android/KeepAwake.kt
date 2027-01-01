package io.github.tiper.vigil.android

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager

/**
 * Keeps the CPU and the Wi-Fi awake for a foreground service, under [tag] in the battery stats.
 * [hold] takes both locks once, however often it's called; [release] lets them go, and does
 * nothing if they aren't held.
 */
internal class KeepAwake(private val context: Context, private val tag: String) {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    fun hold() {
        if (wakeLock != null) return
        wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
            .apply { acquire() }
        @Suppress("DEPRECATION") // Its replacement is only for low-latency audio and games.
        wifiLock = context.applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag)
            ?.apply { acquire() }
    }

    fun release() {
        wakeLock?.release()
        wifiLock?.release()
        wakeLock = null
        wifiLock = null
    }
}
