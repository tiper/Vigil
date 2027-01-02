package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.domain.model.Credentials
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest

class AuthenticatedHttpClientsTest {
    private val door = Credentials("admin", "secret")

    private val HttpClientEngine.isOpen: Boolean get() = coroutineContext[Job]?.isActive == true

    @Test
    fun aCertificateThePlatformCantChooseBuildsNoSecondClient() = runTest {
        val clients = AuthenticatedHttpClients(HttpClient(MockEngine { respondOk() })) { null }
        assertSame(clients.of(door), clients.of(door, "ab12", "192.0.2.10:443"))
    }

    @Test
    fun aReplacedCertificateLetsItsEngineGo() = runTest {
        val engines = mutableListOf<HttpClientEngine>()
        val clients = AuthenticatedHttpClients(HttpClient(MockEngine { respondOk() })) { MockEngine { respondOk() }.also { engines += it } }
        val before = clients.of(door, "ab12", "192.0.2.10:443")
        assertSame(before, clients.of(door, "ab12", "192.0.2.10:443"))
        assertNotSame(before, clients.of(door, "cd34", "192.0.2.10:443"))
        assertFalse(engines[0].isOpen)
        assertTrue(engines[1].isOpen)
    }

    @Test
    fun aCertificateAnotherCameraStillTrustsIsKept() = runTest {
        val engines = mutableListOf<HttpClientEngine>()
        val clients = AuthenticatedHttpClients(HttpClient(MockEngine { respondOk() })) { MockEngine { respondOk() }.also { engines += it } }
        clients.of(null, "ab12", "192.0.2.10:443")
        clients.of(null, "ab12", "192.0.2.11:443")
        clients.of(null, "cd34", "192.0.2.10:443")
        assertTrue(engines[0].isOpen)
    }
}
