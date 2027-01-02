package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.data.network.CertificateCheck
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import javax.net.ssl.SSLContext

internal actual fun cameraHttpEngine(certificate: String?): HttpClientEngine? = OkHttp.create {
    config {
        val check = CertificateCheck(certificate)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(check), null) }
        sslSocketFactory(tls.socketFactory, check)
        // The certificate itself was checked, and one the user chose needn't have the camera's name.
        if (certificate != null) hostnameVerifier { _, _ -> true }
    }
}
