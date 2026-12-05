package io.github.tiper.vigil.android.devicecamera

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PATH
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PORT
import kotlinx.coroutines.awaitCancellation

/**
 * Tells the local network there's an RTSP stream here, as `name`, over mDNS, until cancelled. Vigil's
 * search for cameras finds it that way, and so do NAS recorders that look for cameras.
 */
internal suspend fun Context.announceOnNetwork(name: String) {
    val nsd = getSystemService(NsdManager::class.java) ?: return
    val info = NsdServiceInfo().apply {
        serviceName = name
        serviceType = SERVICE_TYPE
        port = DEVICE_CAMERA_PORT
        setAttribute("path", DEVICE_CAMERA_PATH)
    }
    val listener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit

        // Then the camera is only found by typing its address, as before.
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

private const val SERVICE_TYPE = "_rtsp._tcp"
