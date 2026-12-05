package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.digestAuthorization
import io.ktor.client.plugins.auth.AuthProvider
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.util.Digest

/**
 * HTTP Digest for where ktor's own can't sign: it needs the platform's MD5, which Apple's
 * platforms don't give it, and throws there. This one signs with Vigil's own, as RTSP does. It
 * answers a challenge only, the way ktor's does, never sending a sign-in unasked.
 */
internal class PortableDigestProvider(private val credentials: Credentials) : AuthProvider {
    @Deprecated("Please use sendWithoutRequest function instead", level = DeprecationLevel.ERROR)
    override val sendWithoutRequest: Boolean get() = false

    override fun sendWithoutRequest(request: HttpRequestBuilder): Boolean = false

    override fun isApplicable(auth: HttpAuthHeader): Boolean = auth.authScheme.equals("Digest", ignoreCase = true)

    override suspend fun addRequestHeaders(request: HttpRequestBuilder, authHeader: HttpAuthHeader?) {
        val challenge = authHeader?.render() ?: return
        val uri = request.url.build().encodedPathAndQuery.ifEmpty { "/" }
        val authorization = digestAuthorization(challenge, credentials.username, credentials.password, request.method.value, uri) ?: return
        request.headers[HttpHeaders.Authorization] = authorization
    }

    companion object {
        /** Whether ktor's own Digest can sign here: it can wherever the platform has MD5. */
        val isNeeded: Boolean by lazy { runCatching { Digest("MD5") }.isFailure }
    }
}
