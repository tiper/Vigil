package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.data.network.CertificateCheck
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import io.ktor.network.sockets.Socket
import io.ktor.network.tls.TLSException
import io.ktor.network.tls.tls
import java.security.cert.CertificateException
import kotlinx.coroutines.Dispatchers

/** The JVM's sockets throw their own error for a name without an address. */
internal actual fun nameResolves(host: String): Boolean = true

internal actual suspend fun tlsTransport(host: String, port: Int, certificate: String?, tcp: suspend () -> Socket): RtspTransport {
    val check = CertificateCheck(certificate)
    val socket = tcp()
    return try {
        socket.tls(Dispatchers.IO) {
            trustManager = check
            // Ktor checks the name only when given one, and a certificate chosen by the user needn't have it.
            if (certificate == null) serverName = host
        }.transport()
    } catch (e: Throwable) {
        socket.close()
        val seen = check.seen?.takeIf { (e is TLSException || e is CertificateException) && it != certificate }
        throw seen?.let(RtspException::untrusted) ?: e
    }
}
