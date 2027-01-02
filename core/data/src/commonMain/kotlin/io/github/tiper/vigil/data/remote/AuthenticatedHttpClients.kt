package io.github.tiper.vigil.data.remote

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.httpAuthorization
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.util.AttributeKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One HTTP client per set of credentials and certificate, sharing the engine (connection pool) of
 * each certificate. Building one takes a whole plugin pipeline, which the pan and tilt stick would
 * otherwise do several times a second.
 */
@Inject
@SingleIn(AppScope::class)
internal class AuthenticatedHttpClients(
    private val client: HttpClient,
    /** The engine that accepts only the given certificate; `null` where the platform can't choose. */
    private val engines: PinnedEngines = PinnedEngines(::cameraHttpEngine),
) {
    private val lock = Mutex()
    private val clients = HashMap<Pair<Credentials, String?>, HttpClient>()

    /** A client for each certificate trusted, on an engine of its own; `null` where the platform can't choose. */
    private val pinned = HashMap<String, Pinned?>()

    /** The certificate each camera's address was last asked with. */
    private val places = HashMap<String, String>()

    /**
     * Handles Basic and Digest, whichever the camera challenges with, preferring Digest.
     *
     * @param certificate the SHA-256 of the only certificate to accept, in hex, as the user trusted
     * it for this camera; `null` to go by what the device trusts. Where the platform can't choose,
     * the device's own trust is used either way.
     * @param place the camera's host and port, so the engine for a certificate it no longer shows
     * is let go once no other camera is asked with it.
     */
    suspend fun of(credentials: Credentials?, certificate: String? = null, place: String? = null): HttpClient {
        if (credentials == null && certificate == null) return client
        return lock.withLock {
            if (certificate != null && place != null) places.put(place, certificate)?.takeIf { it != certificate && it !in places.values }?.let(::letGo)
            val pin = certificate?.let { pinned.getOrPut(it) { engines.engine(it)?.let { engine -> Pinned(engine, cameraHttpClient(engine)) } } }
            val base = pin?.client ?: client
            // Where the platform can't choose, a certificate makes no other client.
            if (credentials == null) base else clients.getOrPut(credentials to certificate.takeIf { pin != null }) { base.config { install(signIn(credentials)) } }
        }
    }

    private fun letGo(certificate: String) {
        val pin = pinned.remove(certificate) ?: return
        clients.keys.filter { it.second == certificate }.forEach { clients.remove(it)?.close() }
        pin.client.close()
        pin.engine.close()
    }

    private class Pinned(val engine: HttpClientEngine, val client: HttpClient)
}

/** Makes the engine for a certificate the user trusted. */
internal fun interface PinnedEngines {
    fun engine(certificate: String): HttpClientEngine?
}

/** A client for cameras on [engine], or on the platform's own without one. */
internal fun cameraHttpClient(engine: HttpClientEngine?): HttpClient {
    val config: HttpClientConfig<*>.() -> Unit = {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            // MJPEG responses never finish, so only bound the time between packets.
            socketTimeoutMillis = 15_000
        }
    }
    return engine?.let { HttpClient(it, config) } ?: HttpClient(config)
}

/**
 * Answers a camera that asks for a sign-in, and leaves it at that if it's refused: more tries with
 * the same password can lock the account. Ktor's own `Auth` goes by the order the camera lists its
 * challenges in, and tries Basic after a refused Digest even where the camera never offered it,
 * which shows the password to anyone on the network. A redirect to another host isn't signed in to,
 * as the password is the camera's.
 */
private fun signIn(credentials: Credentials) = createClientPlugin("CameraSignIn") {
    on(Send) { request ->
        // A redirect copies the request before it, attributes included, so this stays the host first asked.
        val camera = request.attributes.computeIfAbsent(CAMERA_HOST) { request.url.host }
        // The sign-in it copies was for another path.
        request.headers.remove(HttpHeaders.Authorization)
        val call = proceed(request)
        if (call.response.status != HttpStatusCode.Unauthorized || !request.url.host.equals(camera, ignoreCase = true)) return@on call
        request.headers[HttpHeaders.Authorization] = httpAuthorization(
            challenges = call.response.headers.getAll(HttpHeaders.WWWAuthenticate).orEmpty(),
            username = credentials.username,
            password = credentials.password,
            method = request.method.value,
            uri = request.url.build().encodedPathAndQuery.ifEmpty { "/" },
            // Many cameras offer nothing else over HTTP.
            basic = true,
        ) ?: return@on call
        proceed(request)
    }
}

private val CAMERA_HOST = AttributeKey<String>("CameraHost")
