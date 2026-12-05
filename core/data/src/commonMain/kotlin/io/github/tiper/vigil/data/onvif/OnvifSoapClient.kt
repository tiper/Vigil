package io.github.tiper.vigil.data.onvif

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifUnauthorizedException
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.rtsp.wsSecurityDigest
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.http.withCharset
import io.ktor.utils.io.charsets.Charsets
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sends SOAP 1.2 requests to ONVIF services. Authenticates with a WS-Security UsernameToken
 * (password digest) and, for devices that insist on it, HTTP Basic/Digest as well.
 */
@Inject
@SingleIn(AppScope::class)
internal class OnvifSoapClient(private val http: CameraHttpDataSource) {
    private val mutex = Mutex()

    /** Cameras (host and port) that refused the UsernameToken, so they aren't sent it again until they refuse a request without it. */
    private val withoutSecurity = HashSet<String>()

    /**
     * @param clockOffsetSeconds device clock minus local clock; the digest's timestamp must match
     *   the device's clock or it is rejected.
     * @param action the WS-Addressing action, which event subscriptions require along with the
     *   address they're sent to.
     * @param reference the reference parameters of the endpoint this goes to, as [referenceParameters] gives them.
     * @return the first element inside the SOAP body.
     */
    suspend fun call(
        url: String,
        body: String,
        credentials: Credentials?,
        clockOffsetSeconds: Long = 0,
        action: String? = null,
        reference: String = "",
    ): XmlElement {
        val camera = runCatching { Url(url).let { "${it.host}:${it.port}" } }.getOrDefault(url)
        val security = credentials?.let { usernameToken(it, Clock.System.now().epochSeconds + clockOffsetSeconds, Random.nextBytes(16)) }
        val addressing = action?.let { addressing(it, url) + reference }
        suspend fun unsigned() = try {
            send(url, body, credentials, listOfNotNull(addressing))
        } catch (e: NotUnderstoodException) {
            throw OnvifException(e.message.orEmpty())
        }
        if (security == null) return unsigned()
        if (mutex.withLock { camera in withoutSecurity }) {
            try {
                return unsigned()
            } catch (refused: OnvifUnauthorizedException) {
                // It may take the token now, after an update, or be another camera at the address:
                // asked with it once, and from then on if it understood.
                return try {
                    mutex.withLock { withoutSecurity -= camera }
                    send(url, body, credentials, listOfNotNull(addressing, security))
                } catch (_: NotUnderstoodException) {
                    mutex.withLock { withoutSecurity += camera }
                    throw refused
                }
            }
        }
        return try {
            send(url, body, credentials, listOfNotNull(addressing, security))
        } catch (_: NotUnderstoodException) {
            // Servers built without WS-Security (Dafang Hacks') refuse the whole request
            // over it; they take the HTTP sign-in, if any, instead.
            unsigned().also { mutex.withLock { withoutSecurity += camera } }
        }
    }

    private suspend fun send(url: String, body: String, credentials: Credentials?, headers: List<String>): XmlElement {
        val reply = http.request(HttpMethod.Post, url, credentials, TextContent(envelope(headers.joinToString("").ifEmpty { null }, body), SOAP_XML))
        val xml = runCatching { XmlElement.parse(reply.body) }.getOrNull()
        val fault = xml?.child("Body")?.child("Fault")
        if (fault != null || !reply.isSuccess) {
            val status = HttpStatusCode.fromValue(reply.status)
            val reason = fault?.find("Text")?.text ?: fault?.find("faultstring")?.text ?: status.toString()
            val codes = fault?.findAll("Value").orEmpty().map { it.text } + listOfNotNull(fault?.find("faultcode")?.text)
            val unauthorized = status == HttpStatusCode.Unauthorized || codes.any { "NotAuthorized" in it }
            throw when {
                unauthorized -> OnvifUnauthorizedException(reason)
                codes.any { it.substringAfter(':') == "MustUnderstand" } -> NotUnderstoodException(reason)
                else -> OnvifException(reason)
            }
        }
        return xml?.child("Body")?.children?.firstOrNull() ?: throw OnvifException("Empty SOAP response")
    }

    /** A SOAP MustUnderstand fault: the server can't handle one of the headers sent. */
    private class NotUnderstoodException(message: String) : Exception(message)

    companion object {
        private val SOAP_XML = ContentType("application", "soap+xml").withCharset(Charsets.UTF_8)

        fun envelope(header: String?, body: String) =
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">""" +
                (header?.let { "<s:Header>$it</s:Header>" } ?: "") +
                "<s:Body>$body</s:Body></s:Envelope>"

        fun addressing(action: String, to: String) =
            """<a:Action s:mustUnderstand="1" xmlns:a="$ADDRESSING">${action.xmlEscaped()}</a:Action>""" +
                """<a:To s:mustUnderstand="1" xmlns:a="$ADDRESSING">${to.xmlEscaped()}</a:To>"""

        /**
         * The headers that go with every request to an endpoint [reference] names. Devices that keep
         * all their subscriptions at one address (Axis) tell them apart by these alone.
         */
        fun referenceParameters(reference: XmlElement): String = reference.child("ReferenceParameters")?.children.orEmpty()
            .joinToString("") { it.toXml(""" a:IsReferenceParameter="true" xmlns:a="$ADDRESSING"""") }

        private const val ADDRESSING = "http://www.w3.org/2005/08/addressing"

        /** `2026-11-02T08:05:09Z` */
        fun timestamp(epochSeconds: Long): String = Instant.fromEpochSeconds(epochSeconds).toString()

        /** WS-Security UsernameToken: digest = Base64(SHA1(nonce + created + password)). */
        fun usernameToken(credentials: Credentials, epochSeconds: Long, nonce: ByteArray): String {
            val created = timestamp(epochSeconds)
            val digest = wsSecurityDigest(nonce, created, credentials.password)
            return """<Security s:mustUnderstand="1" xmlns="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd">""" +
                "<UsernameToken><Username>${credentials.username.xmlEscaped()}</Username>" +
                """<Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">$digest</Password>""" +
                """<Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">${Base64.encode(nonce)}</Nonce>""" +
                """<Created xmlns="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd">$created</Created>""" +
                "</UsernameToken></Security>"
        }
    }
}

internal fun String.xmlEscaped(): String =
    replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

internal class OnvifException(message: String) : Exception(message)
