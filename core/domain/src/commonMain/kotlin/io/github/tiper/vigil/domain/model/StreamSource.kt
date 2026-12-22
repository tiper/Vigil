package io.github.tiper.vigil.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Where and how a camera's picture is fetched. */
sealed interface StreamSource {
    val url: String

    /** `multipart/x-mixed-replace` stream of JPEG frames over HTTP. */
    data class Mjpeg(override val url: String) : StreamSource

    /** A single-JPEG endpoint polled at [refreshInterval]. Works with nearly every IP camera. */
    data class Snapshot(
        override val url: String,
        val refreshInterval: Duration = DEFAULT_REFRESH_INTERVAL,
    ) : StreamSource {
        companion object {
            val DEFAULT_REFRESH_INTERVAL = 1.seconds
        }
    }

    /** RTSP (H.264/H.265) stream, rendered by a platform video player. */
    data class Rtsp(override val url: String) : StreamSource
}

/**
 * UniFi Protect hands out `rtsps://host:7441/token?enableSrtp`, whose SRTP Vigil can't play, and
 * serves the same stream unencrypted at `rtsp://host:7447/token`, which takes no password. Only an
 * address with Protect's `enableSrtp` is changed: any other camera on port 7441 keeps its TLS.
 */
fun StreamSource.withoutProtectTls(): StreamSource {
    if (this !is StreamSource.Rtsp) return this
    val match = PROTECT_URL.matchEntire(url.trim()) ?: return this
    return StreamSource.Rtsp("rtsp://${match.groupValues[1]}:7447/${match.groupValues[2]}")
}

private val PROTECT_URL = Regex("""rtsps://([^/:?#]+):7441/([^?#]*)\?(?:[^#]*&)?enableSrtp(?:[=&#].*)?""", RegexOption.IGNORE_CASE)
