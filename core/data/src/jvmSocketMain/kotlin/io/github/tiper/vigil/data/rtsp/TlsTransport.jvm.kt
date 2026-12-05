package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import io.ktor.network.sockets.Socket
import io.ktor.network.tls.TLSException
import io.ktor.network.tls.tls
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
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

/** Accepts only [certificate] when there is one, and otherwise what the platform does, noting what the camera showed. */
private class CertificateCheck(private val certificate: String?) : X509TrustManager {
    private val platform by lazy {
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    var seen: String? = null
        private set

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val shown = chain.first().sha256().also { seen = it }
        when (certificate) {
            null -> platform.checkServerTrusted(chain, authType)
            shown -> Unit
            else -> throw CertificateException("Not the certificate that was trusted")
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("Only ever a client")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

private fun X509Certificate.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }
