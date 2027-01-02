package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.domain.model.Credentials
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.coroutines.test.runTest

class AuthenticatedHttpClientsTest {
    private val door = Credentials("admin", "secret")

    @Test
    fun aCertificateThePlatformCantChooseBuildsNoSecondClient() = runTest {
        var asked = 0
        val clients = AuthenticatedHttpClients(HttpClient(MockEngine { respondOk() })) { asked++; null }
        assertSame(clients.of(door), clients.of(door, "ab12"))
        assertSame(clients.of(null), clients.of(null, "ab12"))
        assertEquals(1, asked)
    }
}
