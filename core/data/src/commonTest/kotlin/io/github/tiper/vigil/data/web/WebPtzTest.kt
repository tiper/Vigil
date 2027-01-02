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
import io.github.tiper.vigil.domain.usecase.FindWebPtzUseCase
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class WebPtzTest {
    private val requests = mutableListOf<String>()
    private val urls = mutableListOf<String>()
    private val recording = Mutex() // The brands are asked at once.

    /** A camera answering [routes] by method and path (with query); 404 for anything else. */
    private fun client(routes: Map<String, String>): WebPtzClient {
        val engine = MockEngine { request ->
            val line = "${request.method.value} ${request.url.encodedPathAndQuery}${request.text()?.let { " $it" }.orEmpty()}"
            recording.withLock {
                requests += line
                urls += request.url.toString()
            }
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
        val found = withContext(Dispatchers.Default) { DefaultWebPtzRepository(client).find("10.0.0.5", port = null, secure = false, credentials = null) }

        assertEquals(WebPtz(WebPtzBrand.Axis, "http://10.0.0.5"), found)
    }

    @Test
    fun noBrandGetsThePasswordInItsAddressUntilItAnswersAsItself() = runTest {
        val client = client(mapOf("GET /ISAPI/PTZCtrl/channels/1/capabilities" to "<PTZChanelCap/>"))

        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://192.0.2.5"), find(client, "192.0.2.5"))
        assertTrue(requests.none { "s3cr3t" in it }, requests.joinToString("\n"))
    }

    @Test
    fun reolinkSaysWhoItIsBeforeItGetsThePassword() = runTest {
        val client = client(
            linkedMapOf(
                "POST /api.cgi?cmd=Login" to reolinkToken("T1"),
                "POST /api.cgi?cmd=GetPtzPreset&token=T1" to """[{"cmd":"GetPtzPreset","code":0,"value":{"PtzPreset":[]}}]""",
                "POST /api.cgi?cmd=GetPtzPreset" to REOLINK_PLEASE_LOGIN_REPLY,
            ),
        )

        assertEquals(WebPtz(WebPtzBrand.Reolink, "http://192.0.2.5"), find(client, "192.0.2.5"))
        assertTrue("s3cr3t" !in requests.first { "api.cgi" in it }, requests.joinToString("\n"))
        assertTrue(requests.filter { "s3cr3t" in it }.all { it.startsWith("POST /api.cgi?cmd=Login") }, requests.joinToString("\n"))
        assertTrue(urls.none { "s3cr3t" in it }, urls.joinToString("\n"))
    }

    @Test
    fun reolinkCallsCarryATokenNotThePassword() = runTest {
        val camera = ReolinkCamera()
        val client = camera.client()

        client.move(REOLINK, REOLINK_SIGN_IN, PtzVelocity(pan = 1f))

        assertEquals(listOf("/api.cgi?cmd=Login&token=null", "/api.cgi?cmd=PtzCtrl&token=T1"), camera.urls)
        assertTrue(camera.urls.none { "s3cr3t" in it || "user=" in it })
        // The password goes only in the body of the sign-in.
        assertTrue("\"password\":\"s3cr3t\"" in camera.bodies.first())
        assertTrue(camera.bodies.drop(1).none { "s3cr3t" in it })
    }

    @Test
    fun oneReolinkSignInServesManyCalls() = runTest {
        val camera = ReolinkCamera()
        val client = camera.client()

        client.move(REOLINK, REOLINK_SIGN_IN, PtzVelocity(pan = 1f))
        client.stop(REOLINK, REOLINK_SIGN_IN)
        client.presets(REOLINK, REOLINK_SIGN_IN)
        client.goToPreset(REOLINK, REOLINK_SIGN_IN, PtzPreset("1", "Gate"))

        assertEquals(1, camera.logins)
        assertTrue(camera.urls.drop(1).all { it.endsWith("&token=T1") }, camera.urls.joinToString("\n"))
    }

    @Test
    fun aReolinkTokenIsUsedUntilAMinuteBeforeItsLeaseRunsOut() = runTest {
        val time = TestTimeSource()
        val camera = ReolinkCamera(leaseSeconds = 3600)
        val client = camera.client(time)

        client.stop(REOLINK, REOLINK_SIGN_IN)
        time += 58.minutes + 30.seconds
        client.stop(REOLINK, REOLINK_SIGN_IN)
        assertEquals(1, camera.logins)

        time += 1.minutes
        client.stop(REOLINK, REOLINK_SIGN_IN)
        assertEquals(2, camera.logins)
        assertEquals("/api.cgi?cmd=PtzCtrl&token=T2", camera.urls.last())
    }

    @Test
    fun aShortReolinkLeaseKeepsHalfOfItAsItsMargin() = runTest {
        val time = TestTimeSource()
        val camera = ReolinkCamera(leaseSeconds = 60)
        val client = camera.client(time)

        client.stop(REOLINK, REOLINK_SIGN_IN)
        time += 29.seconds
        client.stop(REOLINK, REOLINK_SIGN_IN)
        assertEquals(1, camera.logins)

        time += 2.seconds
        client.stop(REOLINK, REOLINK_SIGN_IN)
        assertEquals(2, camera.logins)
    }

    @Test
    fun aReolinkTokenWithoutALeaseIsUsedUntilTheCameraTurnsItAway() = runTest {
        val time = TestTimeSource()
        val camera = ReolinkCamera(leaseSeconds = null)
        val client = camera.client(time)

        client.stop(REOLINK, REOLINK_SIGN_IN)
        time += 10.hours
        client.stop(REOLINK, REOLINK_SIGN_IN)
        assertEquals(1, camera.logins)

        camera.forget()
        client.stop(REOLINK, REOLINK_SIGN_IN)
        assertEquals(2, camera.logins)
    }

    @Test
    fun aNewReolinkSignInGetsItsOwnToken() = runTest {
        val camera = ReolinkCamera()
        val client = camera.client()

        client.stop(REOLINK, REOLINK_SIGN_IN)
        client.stop(REOLINK, Credentials("admin", "other"))

        assertEquals(2, camera.logins)
    }

    @Test
    fun twoSignInsToOneReolinkKeepTheirOwnTokens() = runTest {
        // Two saved cameras at one address, as a recorder's channels can be, with different users.
        val camera = ReolinkCamera()
        val client = camera.client()

        client.stop(REOLINK, REOLINK_SIGN_IN)
        client.stop(REOLINK, Credentials("viewer", "other"))
        client.stop(REOLINK, REOLINK_SIGN_IN)
        client.stop(REOLINK, Credentials("viewer", "other"))

        assertEquals(2, camera.logins)
    }

    @Test
    fun reolinkCallsMadeTogetherShareOneSignIn() = runTest {
        val camera = ReolinkCamera(signInWaits = true)
        // The camera answers on the test's own scheduler, so once it runs idle the other call has
        // either sent its own sign-in or is waiting for the first one to finish.
        val client = camera.client(dispatcher = StandardTestDispatcher(testScheduler))

        val calls = List(2) { async { client.stop(REOLINK, REOLINK_SIGN_IN) } }
        advanceUntilIdle()
        assertTrue(camera.signInArrived.isCompleted)
        assertEquals(1, camera.urls.count { "cmd=Login" in it }, camera.urls.joinToString("\n"))
        camera.signIn.complete(Unit)
        calls.awaitAll()

        assertEquals(1, camera.logins)
        assertEquals(1, camera.urls.count { "cmd=Login" in it }, camera.urls.joinToString("\n"))
    }

    @Test
    fun aReolinkThatNeverAnswersItsSignInHoldsUpNoOtherCamera() = runTest {
        val camera = ReolinkCamera(signInWaits = true, waitsAt = "192.0.2.5")
        val client = camera.client()

        withContext(Dispatchers.Default) {
            val stuck = async { client.stop(REOLINK, REOLINK_SIGN_IN) }
            camera.signInArrived.await()
            withTimeout(5.seconds) { client.stop(WebPtz(WebPtzBrand.Reolink, "http://192.0.2.6"), REOLINK_SIGN_IN) }
            stuck.cancel()
        }

        assertEquals("/api.cgi?cmd=PtzCtrl&token=T1", camera.urls.last())
    }

    @Test
    fun aReolinkPasswordIsSentExactlyAsItIs() = runTest {
        val password = "a\"b\\c\u0001d"
        val camera = ReolinkCamera()
        val client = camera.client()

        client.stop(REOLINK, Credentials("ad\"min", password))

        val user = Json.parseToJsonElement(camera.bodies.first()).jsonArray[0].jsonObject["param"]!!.jsonObject["User"]!!.jsonObject
        assertEquals(password, user["password"]!!.jsonPrimitive.content)
        assertEquals("ad\"min", user["userName"]!!.jsonPrimitive.content)
    }

    @Test
    fun aReolinkTokenTheCameraNoLongerTakesSignsInOnceMoreAndTriesAgain() = runTest {
        val camera = ReolinkCamera()
        val client = camera.client()
        client.stop(REOLINK, REOLINK_SIGN_IN)
        camera.forget() // As after the camera restarts.

        client.stop(REOLINK, REOLINK_SIGN_IN)

        assertEquals(
            listOf(
                "/api.cgi?cmd=Login&token=null",
                "/api.cgi?cmd=PtzCtrl&token=T1",
                "/api.cgi?cmd=PtzCtrl&token=T1",
                "/api.cgi?cmd=Login&token=null",
                "/api.cgi?cmd=PtzCtrl&token=T2",
            ),
            camera.urls,
        )
    }

    @Test
    fun aReolinkThatNeverTakesItsTokenFailsInsteadOfSigningInAgainAndAgain() = runTest {
        val camera = ReolinkCamera(takesTokens = false)
        val client = camera.client()

        assertFailsWith<WebPtzException> { client.stop(REOLINK, REOLINK_SIGN_IN) }

        assertEquals(2, camera.logins)
        assertEquals(4, camera.urls.size)
    }

    @Test
    fun aRefusedReolinkSignInFailsClearlyWithoutThePassword() = runTest {
        // A camera that quotes what it was sent back in its refusal.
        val camera = ReolinkCamera(refusal = """[{"cmd":"Login","code":1,"error":{"detail":"login failed: s3cr3t","rspCode":-7}}]""")
        val client = camera.client()

        val failure = assertFailsWith<WebPtzException> { client.stop(REOLINK, REOLINK_SIGN_IN) }

        assertEquals("Reolink refused the sign-in (-7)", failure.message)
        assertEquals(listOf("/api.cgi?cmd=Login&token=null"), camera.urls)
    }

    @Test
    fun aReolinkSignInRefusedWithoutACodeSaysSoPlainly() = runTest {
        val client = ReolinkCamera(refusal = """[{"cmd":"Login","code":1}]""").client()

        val failure = assertFailsWith<WebPtzException> { client.stop(REOLINK, REOLINK_SIGN_IN) }

        assertEquals("Reolink refused the sign-in", failure.message)
    }

    @Test
    fun aReolinkSignInSentElsewhereTakesThePasswordNowhere() = runTest {
        // 307 and 308 repeat the request, body and all, where they point.
        for (status in listOf(HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
            requests.clear()
            val engine = MockEngine { request ->
                recording.withLock { requests += "${request.url} ${request.text().orEmpty()}" }
                if (request.url.host == "192.0.2.5") respond("", status, headersOf(HttpHeaders.Location, "http://192.0.2.66/api.cgi?cmd=Login"))
                else respond(reolinkToken("T1"))
            }
            val client = WebPtzClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(engine))))

            val failure = assertFailsWith<WebPtzException> { client.stop(REOLINK, REOLINK_SIGN_IN) }

            assertEquals("HTTP ${status.value}", failure.message)
            assertTrue(requests.none { "192.0.2.66" in it }, requests.joinToString("\n"))
        }
    }

    /**
     * A Reolink camera that hands out tokens T1, T2… and takes each until it [forget]s them. With
     * [signInWaits], a sign-in at [waitsAt] (any address when `null`) waits for [signIn].
     */
    private class ReolinkCamera(
        private val leaseSeconds: Int? = 3600,
        private val takesTokens: Boolean = true,
        private val refusal: String? = null,
        private val signInWaits: Boolean = false,
        private val waitsAt: String? = null,
    ) {
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val signInArrived = CompletableDeferred<Unit>()
        val signIn = CompletableDeferred<Unit>()
        var logins = 0
            private set
        private val tokens = mutableSetOf<String>()
        private val recording = Mutex()

        fun forget() {
            tokens.clear()
        }

        fun client(time: TimeSource = TimeSource.Monotonic, dispatcher: CoroutineDispatcher? = null): WebPtzClient {
            val engine = MockEngine.create {
                dispatcher?.let { this.dispatcher = it }
                addHandler { request ->
                    val command = request.url.parameters["cmd"].orEmpty()
                    recording.withLock {
                        urls += request.url.encodedPathAndQuery
                        bodies += (request.body as? TextContent)?.text.orEmpty()
                    }
                    if (command == "Login" && signInWaits && (waitsAt == null || request.url.host == waitsAt)) {
                        signInArrived.complete(Unit)
                        signIn.await()
                    }
                    when {
                        command == "Login" && refusal != null -> respond(refusal)
                        command == "Login" -> {
                            val token = recording.withLock { "T${++logins}".also { tokens += it } }
                            respond(reolinkToken(token, leaseSeconds))
                        }
                        takesTokens && request.url.parameters["token"] in tokens ->
                            respond("""[{"cmd":"$command","code":0,"value":{"rspCode":200}}]""")
                        else -> respond(REOLINK_PLEASE_LOGIN_REPLY.replace("GetPtzPreset", command))
                    }
                }
            }
            return WebPtzClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(engine))), time)
        }
    }

    @Test
    fun foscamSaysWhoItIsBeforeItGetsThePassword() = runTest {
        val client = client(
            linkedMapOf(
                "GET /cgi-bin/CGIProxy.fcgi?cmd=getPTZSpeed&usr=" to "<CGI_Result><result>0</result><speed>2</speed></CGI_Result>",
                "GET /cgi-bin/CGIProxy.fcgi?cmd=getPTZSpeed" to "<CGI_Result><result>-2</result></CGI_Result>",
            ),
        )

        assertEquals(WebPtz(WebPtzBrand.Foscam, "http://192.0.2.5:88"), find(client, "192.0.2.5"))
        assertTrue("s3cr3t" !in requests.first { "CGIProxy" in it }, requests.joinToString("\n"))
        assertTrue(requests.filter { "s3cr3t" in it }.all { it.startsWith("GET /cgi-bin/CGIProxy.fcgi") }, requests.joinToString("\n"))
    }

    @Test
    fun anOlderFoscamIsFoundThroughItsChallengeNotItsAddress() = runTest {
        val signedIn = mutableListOf<Boolean>()
        val engine = MockEngine { request ->
            recording.withLock { requests += request.url.encodedPathAndQuery }
            if (request.url.encodedPath == "/get_status.cgi") signedIn += request.headers[HttpHeaders.Authorization] != null
            when {
                request.url.encodedPath != "/get_status.cgi" -> respondError(HttpStatusCode.NotFound)
                request.headers[HttpHeaders.Authorization] == null ->
                    respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Basic realm=\"ipcam\""))
                else -> respond("var id='000000000000';\nvar sys_ver='11.37.2.65';")
            }
        }
        val client = WebPtzClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(engine))))

        assertEquals(WebPtz(WebPtzBrand.FoscamLegacy, "http://192.0.2.5"), find(client, "192.0.2.5"))
        assertTrue(requests.none { "s3cr3t" in it }, requests.joinToString("\n"))
        // Nor in a header until it asks for one.
        assertEquals(listOf(false, true), signedIn)
    }

    @Test
    fun aPageThatOnlyLooksLikeAnAnswerGetsNoPassword() = runTest {
        // A web server that answers every address, as a router's or a camera's own pages can.
        val client = client(mapOf("GET" to "<html>Login</html>", "POST" to "[{}]"))

        assertEquals(null, find(client, "192.0.2.5"))
        assertTrue(requests.none { "s3cr3t" in it }, requests.joinToString("\n"))
    }

    @Test
    fun aPageThatOnlyHoldsFoscamsTagGetsNoPassword() = runTest {
        // A page about Foscam's API, and JSON that quotes it.
        for (body in listOf("<html><body><CGI_Result><result>0</result></CGI_Result></body></html>", """{"example":"<CGI_Result>"}""")) {
            requests.clear()
            val client = client(mapOf("GET /cgi-bin/CGIProxy.fcgi" to body))

            assertEquals(null, find(client, "192.0.2.5"), body)
            assertTrue(requests.none { "s3cr3t" in it }, requests.joinToString("\n"))
        }
    }

    @Test
    fun jsonThatIsNotReolinksAnswerGetsNoPassword() = runTest {
        // Another command's answer, and the request echoed back, as a test server might.
        for (body in listOf("""[{"cmd":"Other","code":1}]""", """[{"cmd":"GetPtzPreset","action":1,"param":{"channel":0}}]""")) {
            requests.clear()
            val client = client(mapOf("POST" to body))

            assertEquals(null, find(client, "192.0.2.5"), body)
            assertTrue(requests.none { "s3cr3t" in it }, requests.joinToString("\n"))
        }
    }

    @Test
    fun withoutASignInEachBrandIsStillAsked() = runTest {
        val client = client(mapOf("GET /cgi-bin/CGIProxy.fcgi?cmd=getPTZSpeed" to "<CGI_Result><result>0</result></CGI_Result>"))

        val found = withContext(Dispatchers.Default) { FindWebPtzUseCase(DefaultWebPtzRepository(client))("192.0.2.5", null) }

        assertEquals(WebPtz(WebPtzBrand.Foscam, "http://192.0.2.5:88"), found)
    }

    @Test
    fun anHttpsAddressIsAskedOverHttpsOnly() = runTest {
        val client = client(mapOf("GET /ISAPI/PTZCtrl/channels/1/capabilities" to "<PTZChanelCap/>"))

        assertEquals(WebPtz(WebPtzBrand.Hikvision, "https://192.0.2.5"), find(client, "https://192.0.2.5/"))
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "https://192.0.2.5:8443"), find(client, "https://192.0.2.5:8443/doc/page/login.asp"))
        assertTrue(urls.all { it.startsWith("https://") }, urls.joinToString("\n"))
    }

    @Test
    fun anRtspsAddressIsAskedOverHttpsOnly() = runTest {
        val client = client(mapOf("GET /ISAPI/PTZCtrl/channels/1/capabilities" to "<PTZChanelCap/>"))

        // The stream's port says nothing about the web pages'.
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "https://192.0.2.5"), find(client, "rtsps://192.0.2.5:322/Streaming/Channels/101"))
        assertTrue(urls.all { it.startsWith("https://") }, urls.joinToString("\n"))
        assertEquals(WebPtz(WebPtzBrand.Foscam, "https://192.0.2.5"), FindWebPtzUseCase(DefaultWebPtzRepository(client)).usual(WebPtzBrand.Foscam, "rtsps://192.0.2.5:322/live"))
    }

    /** What adding a camera at [address] finds, signed in with made-up credentials. */
    private suspend fun find(client: WebPtzClient, address: String): WebPtz? =
        // On the real clock: the test's would run out the probes' timeout at once.
        withContext(Dispatchers.Default) { FindWebPtzUseCase(DefaultWebPtzRepository(client))(address, Credentials("admin", "s3cr3t")) }

    private companion object {
        val REOLINK = WebPtz(WebPtzBrand.Reolink, "http://192.0.2.5")
        val REOLINK_SIGN_IN = Credentials("admin", "s3cr3t")
        const val REOLINK_PLEASE_LOGIN_REPLY = """[{"cmd":"GetPtzPreset","code":1,"error":{"detail":"please login first","rspCode":-6}}]"""

        fun reolinkToken(name: String, leaseSeconds: Int? = 3600) =
            """[{"cmd":"Login","code":0,"value":{"Token":{${leaseSeconds?.let { "\"leaseTime\":$it," }.orEmpty()}"name":"$name"}}}]"""
    }

    @Test
    fun readsDirections() {
        assertEquals(WebPtzClient.Direction.Right, WebPtzClient.Direction.of(PtzVelocity(pan = 1f)))
        assertEquals(WebPtzClient.Direction.DownLeft, WebPtzClient.Direction.of(PtzVelocity(pan = -0.5f, tilt = -0.5f)))
        assertEquals(WebPtzClient.Direction.ZoomOut, WebPtzClient.Direction.of(PtzVelocity(zoom = -1f)))
        assertEquals(null, WebPtzClient.Direction.of(PtzVelocity(pan = 0.05f)))
    }
}
