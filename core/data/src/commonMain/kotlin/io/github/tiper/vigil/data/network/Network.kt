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
    causes().firstNotNullOfOrNull {
        when ((it as? RtspException)?.reason) {
            RtspException.Reason.Refused -> FeedFailure.Refused
            RtspException.Reason.UnknownHost -> FeedFailure.UnknownHost
            RtspException.Reason.Unreachable -> FeedFailure.Unreachable
            RtspException.Reason.Untrusted -> FeedFailure.Untrusted
            else -> it.platformConnectFailure()
        }
    }

/** This error and those it wraps, as far down as platforms go. */
internal fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(CAUSES)

/** [connectFailure] for this one error, in the platform's own terms. */
internal expect fun Throwable.platformConnectFailure(): FeedFailure?

/** An IPv4 address of this device with its prefix length, like `192.168.1.20/24`, and the system's name for the interface that has it. */
internal data class InterfaceAddress(val name: String, val address: String)

/** Every one this device has, loopback aside. Empty where the platform won't say, as in browsers. */
internal expect fun interfaceAddresses(): List<InterfaceAddress>

/** This device's addresses on every network it's on, mobile data and VPNs included. */
internal fun deviceAddresses(): List<String> = interfaceAddresses().map { it.address }

/**
 * Those on Wi-Fi and cable, whose neighbours may be asked whether they're cameras. On mobile data
 * the neighbours are strangers, and a VPN's are whoever else is on it.
 *
 * Interfaces are told apart by name, as the flags every platform gives don't reliably mark mobile
 * data. One with a name that isn't known is left out: not asking costs little, as cameras are also
 * asked for by multicast. A VPN that poses as a cable, as some do on Windows, isn't told apart.
 */
internal fun List<InterfaceAddress>.onLocalNetworks(): List<String> =
    filter { (name) -> LOCAL_INTERFACES.any { name.startsWith(it, ignoreCase = true) } }.map { it.address }

/** The network of the camera at [address], when this failure may be for this device not being on it. */
internal fun FeedFailure.otherNetwork(address: String): String? =
    if (isNoConnection) otherNetwork(address, deviceAddresses()) else null

/** Wi-Fi, cable, a hotspot of the device's own and bridges of those, on Android, iOS, macOS, Linux and Windows. */
private val LOCAL_INTERFACES = listOf("wl", "wireless", "swlan", "softap", "ap", "eth", "en", "br")

private const val CAUSES = 8
