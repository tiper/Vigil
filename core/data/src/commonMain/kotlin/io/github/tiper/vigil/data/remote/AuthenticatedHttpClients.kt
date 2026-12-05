package io.github.tiper.vigil.data.remote

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.model.Credentials
import io.ktor.client.HttpClient
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BasicAuthCredentials
import io.ktor.client.plugins.auth.providers.DigestAuthCredentials
import io.ktor.client.plugins.auth.providers.basic
import io.ktor.client.plugins.auth.providers.digest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One HTTP client per set of credentials, sharing the engine (connection pool). Building one takes
 * a whole plugin pipeline, which the pan and tilt stick would otherwise do several times a second.
 */
@Inject
@SingleIn(AppScope::class)
internal class AuthenticatedHttpClients(private val client: HttpClient) {
    private val lock = Mutex()
    private val clients = HashMap<Credentials, HttpClient>()

    /** Handles Basic and Digest, whichever the camera challenges with. */
    suspend fun of(credentials: Credentials?): HttpClient {
        if (credentials == null) return client
        return lock.withLock {
            clients.getOrPut(credentials) {
                client.config {
                    install(Auth) {
                        basic { credentials { BasicAuthCredentials(credentials.username, credentials.password) } }
                        if (PortableDigestProvider.isNeeded) {
                            providers += PortableDigestProvider(credentials)
                        } else {
                            digest { credentials { DigestAuthCredentials(credentials.username, credentials.password) } }
                        }
                    }
                }
            }
        }
    }
}
