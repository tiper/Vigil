package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.digestAuthorization
import io.github.tiper.vigil.rtsp.isSupportedDigest
import io.ktor.client.plugins.auth.AuthProvider
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.auth.HttpAuthHeader

/**
 * HTTP Digest signed as RTSP's is. Ktor's own signs with MD5 whatever algorithm the camera asks
 * for, which is refused like a wrong password, and throws on Apple's platforms, which don't give
 * it MD5. This one answers a challenge only, the way ktor's does, never sending a sign-in unasked.
 */
internal class PortableDigestProvider(private val credentials: Credentials) : AuthProvider {
    @Deprecated("Please use sendWithoutRequest function instead", level = DeprecationLevel.ERROR)
    override val sendWithoutRequest: Boolean get() = false

    override fun sendWithoutRequest(request: HttpRequestBuilder): Boolean = false

    /** Not for an algorithm Vigil doesn't have: the camera may offer another way in. */
    override fun isApplicable(auth: HttpAuthHeader): Boolean = isSupportedDigest(auth.render())

    override suspend fun addRequestHeaders(request: HttpRequestBuilder, authHeader: HttpAuthHeader?) {
        val challenge = authHeader?.render() ?: return
        val uri = request.url.build().encodedPathAndQuery.ifEmpty { "/" }
        val authorization = digestAuthorization(challenge, credentials.username, credentials.password, request.method.value, uri) ?: return
        request.headers[HttpHeaders.Authorization] = authorization
    }
}
