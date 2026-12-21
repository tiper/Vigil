package io.github.tiper.vigil.relay

import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.usecase.PictureShift
import io.github.tiper.vigil.domain.usecase.PtzDrag
import io.github.tiper.vigil.domain.usecase.toCamera
import io.github.tiper.vigil.rtsp.httpAuthorization
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Turns the TV's cameras over ONVIF. The apps' client needs a newer Node.js than the TV's 8, so this is its PTZ part. */
internal class TvPtz(private val camera: (String) -> JsonObject?) {
    private val turning = HashMap<String, Pair<JsonObject, PtzDrag>>()

    /** Moves the picture of the camera [id] by [shift] as seen on screen. */
    suspend fun turn(id: String, shift: PictureShift) {
        val json = camera(id) ?: throw IllegalArgumentException("No camera $id")
        val drag = turning[id]?.takeIf { it.first == json }?.second ?: drag(json).also { turning[id] = json to it }
        drag.turn(shift)
    }

    private fun drag(json: JsonObject): PtzDrag {
        val binding = (json["onvif"] as? JsonObject)?.takeIf { it.bool("supportsPtz") } ?: throw IllegalArgumentException("Can't turn this camera")
        val orientation = (json["orientation"] as? JsonObject).let { o ->
            PictureOrientation(
                Rotation.entries.firstOrNull { it.degrees == o?.get("rotation")?.jsonPrimitive?.intOrNull } ?: Rotation.None,
                o?.bool("mirrored") == true,
            )
        }
        val onvif = TvOnvif(binding.text("deviceServiceUrl").orEmpty(), binding.text("profileToken").orEmpty(), json.text("username"), json.text("password"))
        return PtzDrag(
            step = { onvif.step(orientation.toCamera(it)) },
            move = { onvif.move(orientation.toCamera(it)) },
            stop = { onvif.stop() },
        )
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
}

/** A camera's ONVIF PTZ service, as core:data's OnvifClient drives it, including the same servers' quirks. */
private class TvOnvif(private val device: String, profile: String, private val username: String?, private val password: String?) {
    private val token = profile.xmlEscaped()
    private var clockOffset = 0L
    private var ptz: String? = null

    /** Dafang Hacks' answers a relative move without moving: see OnvifClient.step, whose scale this shares. */
    suspend fun step(amount: PtzVelocity): Boolean {
        val status = try {
            call(service(), """<GetStatus xmlns="$PTZ"><ProfileToken>$token</ProfileToken></GetStatus>""")
        } catch (_: OnvifFault) {
            return false
        }
        val position = POSITION.find(status) ?: return false
        val x = position.groupValues[1].toIntOrNull() ?: return false
        val y = position.groupValues[2].toIntOrNull() ?: return false
        if (abs(x) <= 1 && abs(y) <= 1) return false
        val toX = (x + (amount.pan * STEPS_PER_UNIT).roundToInt()).coerceAtLeast(0)
        val toY = (y + (amount.tilt * STEPS_PER_UNIT).roundToInt()).coerceAtLeast(0)
        call(
            service(),
            """<AbsoluteMove xmlns="$PTZ"><ProfileToken>$token</ProfileToken><Position>""" +
                """<PanTilt x="$toX" y="$toY" xmlns="$SCHEMA"/></Position></AbsoluteMove>""",
        )
        return true
    }

    suspend fun move(velocity: PtzVelocity) {
        call(
            service(),
            """<ContinuousMove xmlns="$PTZ"><ProfileToken>$token</ProfileToken><Velocity>""" +
                """<PanTilt x="${velocity.pan}" y="${velocity.tilt}" xmlns="$SCHEMA"/><Zoom x="0" xmlns="$SCHEMA"/></Velocity></ContinuousMove>""",
        )
    }

    suspend fun stop() {
        call(service(), """<Stop xmlns="$PTZ"><ProfileToken>$token</ProfileToken><PanTilt>true</PanTilt><Zoom>true</Zoom></Stop>""")
    }

    private suspend fun service(): String {
        ptz?.let { return it }
        clockOffset = runCatching { deviceTime(post(device, envelope("", GET_TIME), null).body) - nowSeconds() }.getOrDefault(0)
        val address = XADDR.find(call(device, GET_CAPABILITIES))?.groupValues?.get(1) ?: throw OnvifFault("Camera has no PTZ service")
        // Cameras behind a changed address still give their old one.
        return (withHostOf(address, device) ?: throw OnvifFault("Camera's PTZ service isn't a web address")).also { ptz = it }
    }

    private suspend fun call(url: String, body: String): String {
        val name = username?.takeIf { it.isNotEmpty() }
        var reply = post(url, envelope(name?.let { usernameToken(it, password.orEmpty()) }, body), null)
        // Servers built without WS-Security refuse the whole request over it.
        if (reply.status != 200 && name != null && "MustUnderstand" in reply.body) reply = post(url, envelope("", body), null)
        if (reply.status == 401 && name != null) {
            val authorization = authorizationFor(url, reply.challenges, name, password.orEmpty())
            if (authorization != null) reply = post(url, envelope("", body), authorization)
        }
        if (reply.status != 200) throw OnvifFault("Camera answered ${reply.status}")
        return reply.body
    }

    private fun envelope(security: String?, body: String) =
        """<?xml version="1.0" encoding="UTF-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">""" +
            (security?.takeIf { it.isNotEmpty() }?.let { "<s:Header>$it</s:Header>" } ?: "") + "<s:Body>$body</s:Body></s:Envelope>"

    /** WS-Security UsernameToken: digest = Base64(SHA1(nonce + created + password)). */
    private fun usernameToken(name: String, password: String): String {
        val crypto = require("crypto")
        val nonce = crypto.randomBytes(16)
        val created: dynamic = js("new Date()")
        created.setTime((nowSeconds() + clockOffset) * 1000.0)
        val stamp = (created.toISOString() as String).substringBefore('.') + "Z"
        val digest = crypto.createHash("sha1").update(nonce).update(stamp).update(password).digest("base64") as String
        val encodedNonce = nonce.toString("base64") as String
        return """<Security s:mustUnderstand="1" xmlns="$WSSE"><UsernameToken><Username>${name.xmlEscaped()}</Username>""" +
            """<Password Type="$WSSE_PROFILE#PasswordDigest">$digest</Password>""" +
            """<Nonce EncodingType="$WSSE_MESSAGE#Base64Binary">$encodedNonce</Nonce>""" +
            """<Created xmlns="$WSU">$stamp</Created></UsernameToken></Security>"""
    }

    private class Reply(val status: Int, val body: String, val challenges: List<String>)

    private suspend fun post(url: String, body: String, authorization: String?): Reply = suspendCancellableCoroutine { result ->
        val target = require("url").parse(url)
        val headers = jsObject(
            "Content-Type" to "application/soap+xml; charset=utf-8",
            "Content-Length" to js("Buffer").byteLength(body),
        )
        if (authorization != null) headers["Authorization"] = authorization
        val options = jsObject("hostname" to target.hostname, "port" to target.port, "path" to target.path, "method" to "POST", "headers" to headers)
        val request = require(if (target.protocol == "https:") "https" else "http").request(options) { response: dynamic ->
            val chunks = js("[]")
            response.on("data") { chunk: dynamic -> chunks.push(chunk) }
            response.on("end") {
                val body = js("Buffer").concat(chunks).toString("utf8") as String
                // Node joins a header sent more than once into one, which splits again into each challenge.
                result.resume(Reply(response.statusCode as Int, body, listOfNotNull(response.headers["www-authenticate"] as String?)))
            }
        }
        request.setTimeout(TIMEOUT_MS) { request.abort() }
        request.on("error") { error: dynamic -> if (result.isActive) result.resumeWithException(OnvifFault(error.message as String)) }
        request.end(body)
    }

    private fun deviceTime(reply: String): Long {
        val utc = reply.substringAfter("UTCDateTime")
        fun part(name: String) = Regex("""$name>(\d+)<""").find(utc)!!.groupValues[1].toInt()
        val (year, month, day) = listOf(part("Year"), part("Month"), part("Day"))
        val (hour, minute, second) = listOf(part("Hour"), part("Minute"), part("Second"))
        return (js("Date").UTC(year, month - 1, day, hour, minute, second) as Double).toLong() / 1000
    }

    private fun nowSeconds(): Long = (js("Date.now()") as Double).toLong() / 1000

    private class OnvifFault(message: String) : Exception(message)

    private companion object {
        const val PTZ = "http://www.onvif.org/ver20/ptz/wsdl"
        const val SCHEMA = "http://www.onvif.org/ver10/schema"
        const val WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd"
        const val WSSE_PROFILE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0"
        const val WSSE_MESSAGE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0"
        const val WSU = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd"
        const val GET_TIME = """<GetSystemDateAndTime xmlns="http://www.onvif.org/ver10/device/wsdl"/>"""
        const val GET_CAPABILITIES = """<GetCapabilities xmlns="http://www.onvif.org/ver10/device/wsdl"><Category>All</Category></GetCapabilities>"""
        const val STEPS_PER_UNIT = 2000
        const val TIMEOUT_MS = 3000
        val XADDR = Regex("""<[\w:]*PTZ\b[^>]*>\s*<[\w:]*XAddr>([^<]+)<""")
        val POSITION = Regex("""PanTilt\b[^>]*\bx="([^"]+)"[^>]*\by="([^"]+)"""")
    }
}

private fun String.xmlEscaped(): String =
    replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

/**
 * What answers a camera's [challenges] (its `WWW-Authenticate` values) to [url]: Digest when the
 * camera takes it, and the password as it is (Basic) only over HTTPS, as over plain HTTP anyone on
 * the way could ask for it by answering in the camera's place. `null` when it can't be answered.
 */
internal fun authorizationFor(url: String, challenges: List<String>, username: String, password: String): String? {
    val path = require("url").parse(url).path as String
    return httpAuthorization(challenges, username, password, "POST", path, basic = url.startsWith("https:", ignoreCase = true))
}

/**
 * [address] on [base]'s host and port, as OnvifClient takes a service's: cameras behind a changed
 * address, or a forwarded port, still give their old one. `null` for an address that isn't a web
 * one, such as `mailto:`, which has no host to replace and would keep the one the camera wrote.
 */
internal fun withHostOf(address: String, base: String): String? {
    val url = require("url")
    val target: dynamic = js("new url.URL(address, base)")
    val device: dynamic = js("new url.URL(base)")
    if (target.protocol != "http:" && target.protocol != "https:") return null
    target.hostname = device.hostname
    // The URL leaves out a default port, which on the service's own scheme would mean another one.
    target.port = (device.port as String).ifEmpty { if (device.protocol == "https:") "443" else "80" }
    return target.href as String
}
