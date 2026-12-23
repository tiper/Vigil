package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.onvif.MulticastLock
import io.github.tiper.vigil.data.onvif.OnvifClient
import io.github.tiper.vigil.data.onvif.OnvifSoapClient
import io.github.tiper.vigil.data.onvif.ServiceFinder
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class DefaultOnvifRepositoryTest {
    private val binding = OnvifBinding("http://10.0.0.5/onvif/device_service", "main", supportsPtz = false)
    private val picture = byteArrayOf(1, 2, 3)

    /** What was asked for: the paths fetched, and `ask` for each time the camera was asked where its picture is. */
    private val asked = mutableListOf<String>()

    private fun envelope(body: String) = """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body>$body</s:Body></s:Envelope>"""

    /** A camera that says its picture is at each of [paths] in turn, then the last, and only has one at [served]. */
    private fun repository(vararg paths: String, served: String?): DefaultOnvifRepository {
        var said = 0
        val http = CameraHttpDataSource(
            AuthenticatedHttpClients(
                HttpClient(
                    MockEngine { request ->
                        val text = (request.body as? TextContent)?.text
                        when {
                            request.method == HttpMethod.Get -> {
                                asked += request.url.encodedPath
                                when (served) {
                                    null -> error("no answer")
                                    request.url.encodedPath -> respond(picture)
                                    else -> respondError(HttpStatusCode.NotFound)
                                }
                            }
                            text != null && "GetSnapshotUri" in text -> {
                                asked += "ask"
                                val path = paths[minOf(said++, paths.lastIndex)]
                                respond(envelope("<GetSnapshotUriResponse><MediaUri><Uri>http://10.0.0.5$path</Uri></MediaUri></GetSnapshotUriResponse>"))
                            }
                            text != null && "GetCapabilities" in text -> respond(
                                envelope("<GetCapabilitiesResponse><Capabilities><Media><XAddr>http://10.0.0.5/media</XAddr></Media></Capabilities></GetCapabilitiesResponse>"),
                            )
                            else -> respondError(HttpStatusCode.BadRequest)
                        }
                    },
                ),
            ),
        )
        return DefaultOnvifRepository(OnvifClient(OnvifSoapClient(http)), http, ServiceFinder.None, MulticastLock.None)
    }

    @Test
    fun aPictureThatMovedIsAskedForAgainWhereItIsNow() = runTest {
        val repository = repository("/old", "/new", served = "/new")

        assertContentEquals(picture, repository.snapshot(binding, null))
        assertContentEquals(picture, repository.snapshot(binding, null))

        assertEquals(listOf("ask", "/old", "ask", "/new", "/new"), asked)
    }

    @Test
    fun aPictureThatIsNowhereElseIsNotFetchedTwice() = runTest {
        val repository = repository("/still", served = "/elsewhere")

        assertNull(repository.snapshot(binding, null))

        assertEquals(listOf("ask", "/still", "ask"), asked)
    }

    @Test
    fun aCameraThatDoesNotAnswerIsNotAskedWhereItsPictureIs() = runTest {
        val repository = repository("/still", served = null)

        repeat(2) { assertNull(repository.snapshot(binding, null)) }

        assertEquals(listOf("ask", "/still", "/still"), asked)
    }

    @Test
    fun lookingForCamerasOnNoNetworkSaysSo() {
        assertFailsWith<IllegalStateException> { checkOnANetwork(emptyList()) }
        checkOnANetwork(listOf("192.0.2.7"))
    }
}
