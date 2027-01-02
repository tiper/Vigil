package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.remote.RefusedCertificate
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Accepts only [certificate], the SHA-256 of one in hex, when there is one, and otherwise what the
 * platform does, noting what the camera showed. A certificate the platform or the pin turns down is
 * reported with [UntrustedCertificateException], which says what was shown.
 *
 * @param trust what to go by in place of the platform, for tests.
 */
internal class CertificateCheck(private val certificate: String?, private val trust: X509TrustManager? = null) : X509ExtendedTrustManager() {
    private val platform by lazy {
        trust ?: TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    /** What the camera showed last, for a check made for one connection, as RTSP's is. */
    var seen: String? = null
        private set

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = check(chain) { platform.checkServerTrusted(chain, authType) }

    // Android's own check needs the connection, to know the host's name.
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = check(chain) {
        (platform as? X509ExtendedTrustManager)?.checkServerTrusted(chain, authType, socket) ?: platform.checkServerTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = check(chain) {
        (platform as? X509ExtendedTrustManager)?.checkServerTrusted(chain, authType, engine) ?: platform.checkServerTrusted(chain, authType)
    }

    private inline fun check(chain: Array<X509Certificate>, byPlatform: () -> Unit) {
        val shown = chain.first().sha256().also { seen = it }
        when (certificate) {
            null -> try {
                byPlatform()
            } catch (e: CertificateException) {
                throw UntrustedCertificateException(shown, e)
            }
            shown -> Unit
            else -> throw UntrustedCertificateException(shown)
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("Only ever a client")

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = throw CertificateException("Only ever a client")

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = throw CertificateException("Only ever a client")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** The camera showed [certificate], which neither the device nor the user trusts for it. */
internal class UntrustedCertificateException(override val certificate: String, cause: Throwable? = null) :
    CertificateException("The camera's certificate isn't trusted", cause), RefusedCertificate

private fun X509Certificate.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }
