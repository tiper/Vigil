package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import io.ktor.network.sockets.Socket
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFRelease
import platform.Network.nw_connection_cancel
import platform.Network.nw_connection_create
import platform.Network.nw_connection_receive
import platform.Network.nw_connection_send
import platform.Network.nw_connection_set_queue
import platform.Network.nw_connection_set_state_changed_handler
import platform.Network.nw_connection_start
import platform.Network.nw_connection_state_failed
import platform.Network.nw_connection_state_ready
import platform.Network.nw_connection_t
import platform.Network.nw_content_context_create
import platform.Network.nw_endpoint_create_host
import platform.Network.nw_error_domain_dns
import platform.Network.nw_error_domain_posix
import platform.Network.nw_error_domain_tls
import platform.Network.nw_error_get_error_code
import platform.Network.nw_error_get_error_domain
import platform.Network.nw_parameters_create_secure_tcp
import platform.Network.nw_tls_copy_sec_protocol_options
import platform.Network._nw_parameters_configure_protocol_default_configuration
import platform.Security.SecCertificateCopyData
import platform.Security.SecTrustEvaluateWithError
import platform.Security.SecTrustGetCertificateAtIndex
import platform.Security.SecTrustRef
import platform.Security.sec_protocol_options_set_verify_block
import platform.Security.sec_trust_copy_ref
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_data_apply
import platform.darwin.dispatch_data_create
import platform.darwin.dispatch_data_get_size
import platform.darwin.dispatch_get_global_queue
import platform.posix.ECONNREFUSED
import platform.posix.addrinfo
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.memcpy

/** Ktor reports a failed lookup as whichever socket error came last, so the question is asked again here. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun nameResolves(host: String): Boolean = memScoped {
    val found = alloc<CPointerVar<addrinfo>>()
    val resolved = getaddrinfo(host, null, null, found.ptr) == 0
    if (resolved) freeaddrinfo(found.value)
    resolved
}

/** Network.framework, as Ktor has no TLS on iOS. */
@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun tlsTransport(host: String, port: Int, certificate: String?, tcp: suspend () -> Socket): RtspTransport {
    val ready = CompletableDeferred<Unit>()
    val connection = nw_connection_create(
        nw_endpoint_create_host(host, port.toString()),
        nw_parameters_create_secure_tcp(
            { tls ->
                sec_protocol_options_set_verify_block(
                    nw_tls_copy_sec_protocol_options(tls),
                    { _, trust, done ->
                        val chain = sec_trust_copy_ref(trust)
                        val shown = chain.sha256()
                        val accepted = if (certificate != null) shown == certificate else SecTrustEvaluateWithError(chain, null)
                        CFRelease(chain)
                        if (!accepted) ready.completeExceptionally(RtspException.untrusted(shown))
                        done?.invoke(accepted)
                    },
                    queue(),
                )
            },
            _nw_parameters_configure_protocol_default_configuration,
        ),
    )
    nw_connection_set_state_changed_handler(connection) { state, error ->
        val domain = error?.let(::nw_error_get_error_domain)
        val refused = domain == nw_error_domain_posix && nw_error_get_error_code(error) == ECONNREFUSED
        val failure = when {
            refused -> RtspException("$host:$port refused the connection", RtspException.Reason.Refused)
            domain == nw_error_domain_dns -> RtspException("No address for $host", RtspException.Reason.UnknownHost)
            else -> RtspException("Couldn't reach $host:$port", RtspException.Reason.Unreachable)
        }
        when {
            state == nw_connection_state_ready -> ready.complete(Unit)
            // Waiting only means no way there yet, and retries by itself, unless the camera turned the connection down,
            // nobody knows its name, or it's the certificate that was turned down.
            state == nw_connection_state_failed || refused || domain == nw_error_domain_dns || domain == nw_error_domain_tls ->
                ready.completeExceptionally(failure)
        }
    }
    nw_connection_set_queue(connection, queue())
    nw_connection_start(connection)
    try {
        ready.await()
    } catch (e: Throwable) {
        nw_connection_cancel(connection)
        throw e
    }
    return NetworkTransport(connection)
}

/** The SHA-256 of the camera's own certificate, in hex. */
@OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
private fun SecTrustRef?.sha256(): String {
    val der = SecCertificateCopyData(SecTrustGetCertificateAtIndex(this, 0))
    val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
    digest.usePinned { CC_SHA256(CFDataGetBytePtr(der), CFDataGetLength(der).convert(), it.addressOf(0)) }
    CFRelease(der)
    return digest.joinToString("") { it.toString(16).padStart(2, '0') }
}

@OptIn(ExperimentalForeignApi::class)
private fun queue() = dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.convert(), 0u)

@OptIn(ExperimentalForeignApi::class)
private class NetworkTransport(private val connection: nw_connection_t) : RtspTransport {
    // Not the system's default context: Kotlin can't take that object.
    private val sending = nw_content_context_create("rtsp")

    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = suspendCancellableCoroutine { reader ->
        nw_connection_receive(connection, 1u, length.convert()) { content, _, _, error ->
            when {
                content != null -> {
                    buffer.usePinned { pinned ->
                        dispatch_data_apply(content) { _, at, bytes, size ->
                            memcpy(pinned.addressOf(offset + at.toInt()), bytes, size)
                            true
                        }
                    }
                    reader.resume(dispatch_data_get_size(content).toInt())
                }
                error != null -> reader.resumeWithException(RtspException("The connection dropped"))
                else -> reader.resume(-1)
            }
        }
    }

    override suspend fun write(bytes: ByteArray) = suspendCancellableCoroutine { writer ->
        val data = bytes.usePinned { dispatch_data_create(it.addressOf(0), bytes.size.convert(), queue(), null) }
        nw_connection_send(connection, data, sending, false) { error ->
            if (error == null) writer.resume(Unit) else writer.resumeWithException(RtspException("The connection dropped"))
        }
    }

    override fun close() = nw_connection_cancel(connection)
}
