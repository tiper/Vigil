package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.data.network.CertificateCheck
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

internal actual fun cameraHttpEngine(certificate: String?): HttpClientEngine? = cameraHttpEngine(certificate, trust = null)

/** [cameraHttpEngine] going by [trust] in place of the platform, when given, for tests. */
internal fun cameraHttpEngine(certificate: String?, trust: X509TrustManager?): HttpClientEngine = OkHttp.create {
    config {
        val check = CertificateCheck(certificate, trust)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(check), null) }
        sslSocketFactory(tls.socketFactory, check)
        // The certificate itself was checked, and one the user chose needn't have the camera's name.
        if (certificate != null) hostnameVerifier { _, _ -> true }
    }
}
