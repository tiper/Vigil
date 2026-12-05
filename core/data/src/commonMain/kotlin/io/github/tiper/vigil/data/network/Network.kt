package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.isNoConnection
import io.github.tiper.vigil.domain.model.otherNetwork
import io.github.tiper.vigil.rtsp.RtspException

/**
 * Why no connection was made, from whatever the platform threw or something it wraps: refused, a
 * name nobody knows, a certificate nobody vouches for, or no answer. `null` when it doesn't say.
 */
internal fun Throwable.connectFailure(): FeedFailure? =
    generateSequence(this) { it.cause }.take(CAUSES).firstNotNullOfOrNull {
        when ((it as? RtspException)?.reason) {
            RtspException.Reason.Refused -> FeedFailure.Refused
            RtspException.Reason.UnknownHost -> FeedFailure.UnknownHost
            RtspException.Reason.Unreachable -> FeedFailure.Unreachable
            else -> it.platformConnectFailure()
        }
    }

/** [connectFailure] for this one error, in the platform's own terms. */
internal expect fun Throwable.platformConnectFailure(): FeedFailure?

/**
 * This device's IPv4 addresses with their prefix lengths, like `192.168.1.20/24`, loopback aside.
 * Empty where the platform won't say, as in browsers.
 */
internal expect fun deviceAddresses(): List<String>

/** The network of the camera at [address], when this failure may be for this device not being on it. */
internal fun FeedFailure.otherNetwork(address: String): String? =
    if (isNoConnection) otherNetwork(address, deviceAddresses()) else null

private const val CAUSES = 8
