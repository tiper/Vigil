package io.github.tiper.vigil.android.devicecamera

/**
 * What the microphone is for: sound [offered] to viewers, [streamed] to one watching now, and
 * [alerts] for whoever subscribed to them. It records for either of the last two.
 */
internal data class Microphone(val offered: Boolean, val streamed: Boolean, val alerts: Boolean) {
    val inUse: Boolean get() = streamed || alerts
}

/**
 * The microphone for sound [offered] to viewers, while someone is [watched], and for [subscribed]
 * sound alerts. Only sound on offer is streamed; alerts don't depend on it.
 */
internal fun microphone(offered: Boolean, watched: Boolean, subscribed: Boolean) = Microphone(offered, offered && watched, subscribed)
