package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.RtspConnector
import kotlinx.coroutines.CoroutineDispatcher

internal actual fun rtspConnector(dispatcher: CoroutineDispatcher): RtspConnector? = null

internal actual val playsRtsp: Boolean get() = relayAvailable()

// rtsp-player.js knows whether the page was given a relay (?rtspRelay=).
private fun relayAvailable(): Boolean = js("!!(globalThis.vigilRtsp && globalThis.vigilRtsp.available())")
