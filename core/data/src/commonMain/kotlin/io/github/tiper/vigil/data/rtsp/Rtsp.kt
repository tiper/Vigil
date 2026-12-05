package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.RtspConnector
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CoroutineDispatcher

/** TCP connections for RTSP; `null` in browsers, which have no sockets (the relay connects instead). */
internal expect fun rtspConnector(dispatcher: CoroutineDispatcher): RtspConnector?

/** Whether RTSP video can show at all; in browsers only through the relay. */
internal expect val playsRtsp: Boolean

/** The camera's address for a player that opens it itself, with credentials embedded (`rtsp://user:pass@host/…`). */
internal fun rtspPlaybackUrl(url: String, credentials: Credentials?): String {
    if (credentials == null) return url
    val scheme = url.substringBefore("://")
    val rest = url.substringAfter("://")
    if ('@' in rest.substringBefore('/')) return url
    return "$scheme://${credentials.username.encodeURLParameter()}:${credentials.password.encodeURLParameter()}@$rest"
}
