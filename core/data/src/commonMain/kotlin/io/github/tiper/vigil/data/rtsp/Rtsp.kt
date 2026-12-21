package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspConnector
import io.ktor.http.encodeURLParameter
import kotlin.time.Duration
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

/**
 * An [RtspClient] for [url], signed in as [credentials], whose log shows the address as the shared
 * stream paths do, with placeholders for any sign-in in it.
 */
internal fun rtspClient(
    url: String,
    credentials: Credentials?,
    connector: RtspConnector,
    timeout: Duration = RtspClient.DEFAULT_TIMEOUT,
    certificate: String? = null,
) = RtspClient(url, credentials?.username, credentials?.password, connector, timeout, certificate, shownPath = shownPath(url, credentials))

/** [url]'s path and query with placeholders for [credentials] and any other sign-in; `null` for one that can't be cleaned. */
internal fun shownPath(url: String, credentials: Credentials?): String? = StreamPaths.of(url, null, credentials)?.main
