package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifUnauthorizedException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class OnvifSoapClientTest {
    private val sent = mutableListOf<TextContent>()

    private fun soap(answer: MockRequestHandleScope.() -> HttpResponseData) = OnvifSoapClient(
        CameraHttpDataSource(
            AuthenticatedHttpClients(
                HttpClient(
                    MockEngine { request ->
                        sent += request.body as TextContent
                        answer()
                    },
                ),
            ),
        ),
    )

    private fun envelope(body: String) = """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body>$body</s:Body></s:Envelope>"""

    private fun fault(code: String, reason: String = "No") =
        envelope("<s:Fault><s:Code><s:Value>$code</s:Value></s:Code><s:Reason><s:Text>$reason</s:Text></s:Reason></s:Fault>")

    private suspend fun OnvifSoapClient.call(credentials: Credentials? = null) =
        call("http://10.0.0.5/onvif/device_service", "<Ask/>", credentials)

    @Test
    fun answersWithTheFirstElementOfTheBody() = runTest {
        assertEquals("Answer", soap { respond(envelope("<Answer/>")) }.call().name)
        assertEquals("application/soap+xml; charset=UTF-8", sent.single().contentType.toString())
        assertTrue("<s:Body><Ask/></s:Body>" in sent.single().text)
    }

    @Test
    fun aRefusedSignInIsUnauthorizedBothWays() = runTest {
        assertFailsWith<OnvifUnauthorizedException> { soap { respondError(HttpStatusCode.Unauthorized) }.call() }
        assertFailsWith<OnvifUnauthorizedException> { soap { respond(fault("ter:NotAuthorized"), HttpStatusCode.BadRequest) }.call() }
    }

    @Test
    fun aFaultGivesItsReason() = runTest {
        val failure = assertFailsWith<OnvifException> { soap { respond(fault("ter:Action", "Not today"), HttpStatusCode.InternalServerError) }.call() }
        assertEquals("Not today", failure.message)
    }

    @Test
    fun anErrorWithoutAFaultGivesItsStatus() = runTest {
        val failure = assertFailsWith<OnvifException> { soap { respondError(HttpStatusCode.ServiceUnavailable) }.call() }
        assertEquals("503 Service Unavailable", failure.message)
    }

    @Test
    fun aServerThatDoesNotUnderstandWsSecurityIsAskedAgainWithout() = runTest {
        var answers = 0
        val soap = soap { if (answers++ == 0) respond(fault("s:MustUnderstand"), HttpStatusCode.BadRequest) else respond(envelope("<Answer/>")) }

        assertEquals("Answer", soap.call(Credentials("admin", "secret")).name)
        assertTrue("UsernameToken" in sent[0].text)
        assertFalse("UsernameToken" in sent[1].text)
    }

    @Test
    fun aServerWithoutWsSecurityIsAskedWithoutItFromThenOn() = runTest {
        var answers = 0
        val soap = soap { if (answers++ == 0) respond(fault("s:MustUnderstand"), HttpStatusCode.BadRequest) else respond(envelope("<Answer/>")) }
        val credentials = Credentials("admin", "secret")

        soap.call(credentials)
        // Another service on the same camera: one trip, not two.
        assertEquals("Answer", soap.call("http://10.0.0.5/onvif/ptz_service", "<Ask/>", credentials).name)

        assertEquals(3, sent.size)
        assertFalse("UsernameToken" in sent[2].text)
    }

    @Test
    fun aServerThatNowWantsWsSecurityIsAskedWithItAgain() = runTest {
        var answers = 0
        val soap = soap {
            when (answers++) {
                0 -> respond(fault("s:MustUnderstand"), HttpStatusCode.BadRequest)
                // New firmware, or another camera at the address: it refuses what isn't signed.
                2 -> respond(fault("ter:NotAuthorized"), HttpStatusCode.BadRequest)
                else -> respond(envelope("<Answer/>"))
            }
        }
        val credentials = Credentials("admin", "secret")

        soap.call(credentials)
        assertEquals("Answer", soap.call(credentials).name)
        soap.call(credentials)

        assertEquals(listOf(true, false, false, true, true), sent.map { "UsernameToken" in it.text })
    }

    @Test
    fun aServerWithoutWsSecurityThatRefusesTheSignInStaysOneWithout() = runTest {
        var answers = 0
        val soap = soap {
            when {
                answers++ == 1 -> respond(envelope("<Answer/>"))
                "UsernameToken" in sent.last().text -> respond(fault("s:MustUnderstand"), HttpStatusCode.BadRequest)
                else -> respondError(HttpStatusCode.Unauthorized)
            }
        }
        val credentials = Credentials("admin", "secret")

        soap.call(credentials)
        repeat(2) { assertFailsWith<OnvifUnauthorizedException> { soap.call(credentials) } }

        // Each refusal is checked with the token once, and no more.
        assertEquals(listOf(true, false, false, true, false, true), sent.map { "UsernameToken" in it.text })
    }

    @Test
    fun aServerThatUnderstandsNeitherWayFailsLikeAnyOther() = runTest {
        val soap = soap { respond(fault("s:MustUnderstand", "Not understood"), HttpStatusCode.BadRequest) }

        val failure = assertFailsWith<OnvifException> { soap.call(Credentials("admin", "secret")) }

        assertEquals("Not understood", failure.message)
        assertEquals(2, sent.size)
    }
}
