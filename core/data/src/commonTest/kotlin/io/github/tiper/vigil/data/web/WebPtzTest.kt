package io.github.tiper.vigil.data.web

import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.repository.DefaultWebPtzRepository
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class WebPtzTest {
    private val requests = mutableListOf<String>()

    /** A camera answering [routes] by method and path (with query); 404 for anything else. */
    private fun client(routes: Map<String, String>): WebPtzClient {
        val engine = MockEngine { request ->
            val line = "${request.method.value} ${request.url.encodedPathAndQuery}${request.text()?.let { " $it" }.orEmpty()}"
            requests += line
            routes.entries.firstOrNull { (route, _) -> line.startsWith(route) }?.let { respond(it.value) } ?: respondError(HttpStatusCode.NotFound)
        }
        return WebPtzClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(engine))))
    }

    private fun HttpRequestData.text() = (body as? TextContent)?.text

    @Test
    fun hikvisionMovesStopsAndListsPresets() = runTest {
        val presets = "<PTZPresetList><PTZPreset><enabled>true</enabled><id>1</id><presetName>Gate</presetName></PTZPreset>" +
            "<PTZPreset><enabled>false</enabled><id>2</id><presetName></presetName></PTZPreset></PTZPresetList>"
        val client = client(mapOf("PUT" to "<ResponseStatus/>", "GET /ISAPI/PTZCtrl/channels/1/presets" to presets))
        val camera = WebPtz(WebPtzBrand.Hikvision, "http://10.0.0.5/")

        client.move(camera, null, PtzVelocity(pan = 0.5f, tilt = -1f))
        client.stop(camera, null)
        client.goToPreset(camera, null, PtzPreset("1", "Gate"))

        assertEquals(listOf(PtzPreset("1", "Gate")), client.presets(camera, null))
        assertEquals(
            listOf(
                "PUT /ISAPI/PTZCtrl/channels/1/continuous ${WebPtzClient.hikvisionMove(50, -100, 0)}",
                "PUT /ISAPI/PTZCtrl/channels/1/continuous ${WebPtzClient.hikvisionMove(0, 0, 0)}",
                "PUT /ISAPI/PTZCtrl/channels/1/presets/1/goto",
                "GET /ISAPI/PTZCtrl/channels/1/presets",
            ),
            requests,
        )
    }

    @Test
    fun dahuaStopsWithTheCommandItMovedWith() = runTest {
        val client = client(
            mapOf(
                "GET /cgi-bin/ptz.cgi?action=getPresets" to "presets[0].Index=3\r\npresets[0].Name=Gate\r\n",
                "GET /cgi-bin/ptz.cgi" to "OK\r\n",
            ),
        )
        val camera = WebPtz(WebPtzBrand.Dahua, "http://10.0.0.5")

        client.move(camera, null, PtzVelocity(pan = -1f, tilt = 1f))
        client.stop(camera, null)

        assertEquals(listOf(PtzPreset("3", "Gate")), client.presets(camera, null))
        assertEquals(
            listOf(
                "GET /cgi-bin/ptz.cgi?action=start&channel=0&code=LeftUp&arg1=8&arg2=8&arg3=0",
                "GET /cgi-bin/ptz.cgi?action=stop&channel=0&code=LeftUp&arg1=0&arg2=0&arg3=0",
                "GET /cgi-bin/ptz.cgi?action=getPresets&channel=0",
            ),
            requests,
        )
    }

    @Test
    fun foscamSignsInThroughTheUrl() = runTest {
        val client = client(mapOf("GET /cgi-bin/CGIProxy.fcgi" to "<CGI_Result><result>0</result></CGI_Result>"))

        client.move(WebPtz(WebPtzBrand.Foscam, "http://10.0.0.5:88"), Credentials("admin", "a&b"), PtzVelocity(zoom = 1f))

        assertEquals(listOf("GET /cgi-bin/CGIProxy.fcgi?cmd=zoomIn&usr=admin&pwd=a%26b"), requests)
    }

    @Test
    fun findsTheBrandThatAnswers() = runTest {
        val client = client(mapOf("GET /axis-cgi/com/ptz.cgi?camera=1&query=position" to "pan=10\ntilt=0\n"))

        // On the real clock: the test's would run out the probes' timeout at once.
        val found = withContext(Dispatchers.Default) { DefaultWebPtzRepository(client).find("10.0.0.5", port = null, credentials = null) }

        assertEquals(WebPtz(WebPtzBrand.Axis, "http://10.0.0.5"), found)
    }

    @Test
    fun readsDirections() {
        assertEquals(WebPtzClient.Direction.Right, WebPtzClient.Direction.of(PtzVelocity(pan = 1f)))
        assertEquals(WebPtzClient.Direction.DownLeft, WebPtzClient.Direction.of(PtzVelocity(pan = -0.5f, tilt = -0.5f)))
        assertEquals(WebPtzClient.Direction.ZoomOut, WebPtzClient.Direction.of(PtzVelocity(zoom = -1f)))
        assertEquals(null, WebPtzClient.Direction.of(PtzVelocity(pan = 0.05f)))
    }
}
