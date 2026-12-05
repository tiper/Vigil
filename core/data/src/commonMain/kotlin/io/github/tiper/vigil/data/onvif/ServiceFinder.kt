package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.sync.DnsSdService
import kotlin.time.Duration

/**
 * The platform's own DNS-SD browser. Where the system keeps mDNS for every app, as Android does,
 * other phones answer it but not a question an app sends by hand.
 */
internal fun interface ServiceFinder {
    /** The instances of [type] (e.g. `_rtsp._tcp`) seen within [timeout]. */
    suspend fun find(type: String, timeout: Duration): List<DnsSdService>

    companion object {
        /** Where asking by hand is all there is. */
        val None = ServiceFinder { _, _ -> emptyList() }
    }
}

internal expect fun serviceFinder(context: PlatformContext): ServiceFinder
