package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.domain.model.FeedFailure
import java.net.ConnectException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

internal actual fun Throwable.platformConnectFailure(): FeedFailure? = when (this) {
    is UnknownHostException, is UnresolvedAddressException -> FeedFailure.UnknownHost
    // Also what a network out of reach and a connection that timed out throw. OkHttp says which only in the cause.
    is ConnectException -> if (generateSequence<Throwable>(this) { it.cause }.any { it.saysRefused() }) FeedFailure.Refused else FeedFailure.Unreachable
    is NoRouteToHostException, is SocketTimeoutException -> FeedFailure.Unreachable
    is SSLHandshakeException, is SSLPeerUnverifiedException, is CertificateException -> FeedFailure.Untrusted
    else -> null
}

private fun Throwable.saysRefused(): Boolean = message.orEmpty().contains("refused", ignoreCase = true)

internal actual fun interfaceAddresses(): List<InterfaceAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { network ->
            network.interfaceAddresses.filter { it.address is Inet4Address }
                .map { InterfaceAddress(network.name, "${it.address.hostAddress}/${it.networkPrefixLength}") }
        }
        .toList()
}.getOrDefault(emptyList())

/** The interfaces a multicast can go out of and be joined on: up, not loopback or virtual, with an IPv4 address. */
internal fun multicastInterfaces(): List<NetworkInterface> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter {
        it.isUp && !it.isLoopback && it.supportsMulticast() && !it.isVirtual && it.inetAddresses.toList().any { address -> address is Inet4Address }
    }
}.getOrDefault(emptyList())
