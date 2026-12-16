package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.domain.model.FeedFailure
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import io.ktor.utils.io.errors.PosixException
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSURLErrorServerCertificateHasBadDate
import platform.Foundation.NSURLErrorServerCertificateHasUnknownRoot
import platform.Foundation.NSURLErrorServerCertificateNotYetValid
import platform.Foundation.NSURLErrorServerCertificateUntrusted
import platform.Foundation.NSUnderlyingErrorKey
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.ECONNREFUSED
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_UP
import platform.posix.sockaddr_in

internal actual fun Throwable.platformConnectFailure(): FeedFailure? = when (this) {
    // Ktor's sockets, which RTSP runs on.
    is PosixException -> if (errno == ECONNREFUSED) FeedFailure.Refused else null
    // URLSession, which HTTP runs on.
    is DarwinHttpRequestException -> origin.takeIf { it.domain == NSURLErrorDomain }?.let { error ->
        when (error.code) {
            NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed -> FeedFailure.UnknownHost
            // Also what a camera that's off gets, on a network that says so at once.
            NSURLErrorCannotConnectToHost -> if (error.isRefused()) FeedFailure.Refused else FeedFailure.Unreachable
            NSURLErrorSecureConnectionFailed,
            NSURLErrorServerCertificateHasBadDate,
            NSURLErrorServerCertificateUntrusted,
            NSURLErrorServerCertificateHasUnknownRoot,
            NSURLErrorServerCertificateNotYetValid,
            -> FeedFailure.Untrusted
            else -> null
        }
    }
    else -> null
}

/** Whether the socket under this error, or under one it wraps, failed with `ECONNREFUSED`. */
private fun NSError.isRefused(): Boolean = generateSequence(this) { it.userInfo[NSUnderlyingErrorKey] as? NSError }.take(4).any { error ->
    (error.userInfo[STREAM_ERROR_DOMAIN] as? Number)?.toInt() == POSIX_STREAM_ERRORS && (error.userInfo[STREAM_ERROR_CODE] as? Number)?.toInt() == ECONNREFUSED
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun interfaceAddresses(): List<InterfaceAddress> = memScoped {
    val first = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(first.ptr) != 0) return emptyList()
    try {
        generateSequence(first.value) { it.pointed.ifa_next }.mapNotNull { entry ->
            val flags = entry.pointed.ifa_flags.toInt()
            if (flags and IFF_UP == 0 || flags and IFF_LOOPBACK != 0) return@mapNotNull null
            val address = entry.pointed.ifa_addr?.takeIf { it.pointed.sa_family.toInt() == AF_INET } ?: return@mapNotNull null
            val mask = entry.pointed.ifa_netmask ?: return@mapNotNull null
            // Both in network byte order: the first number is the lowest byte.
            val ip = address.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr
            val bits = mask.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr.countOneBits()
            InterfaceAddress(
                name = entry.pointed.ifa_name?.toKString().orEmpty(),
                address = (0..3).joinToString(".") { (ip shr (8 * it) and 0xFFu).toString() } + "/$bits",
            )
        }.toList()
    } finally {
        freeifaddrs(first.value)
    }
}

/** CFNetwork's keys for the socket error under a failed request; `1` is `kCFStreamErrorDomainPOSIX`. */
private const val STREAM_ERROR_DOMAIN = "_kCFStreamErrorDomainKey"
private const val STREAM_ERROR_CODE = "_kCFStreamErrorCodeKey"
private const val POSIX_STREAM_ERRORS = 1
