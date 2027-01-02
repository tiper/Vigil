package io.github.tiper.vigil.data.web

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.onvif.XmlElement
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.remote.HttpReply
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLParameter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Speaks each brand's own web API for pan, tilt, zoom and presets. Velocities are ONVIF's: -1 to
 * 1, with positive tilt up and positive zoom in.
 */
@Inject
@SingleIn(AppScope::class)
internal class WebPtzClient(
    private val http: CameraHttpDataSource,
    /** When a Reolink token runs out: a test's own clock, in tests. */
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    /** The command each Dahua camera is moving with, which it wants again to stop. */
    private val dahuaMoves = mutableMapOf<String, String>()

    /** Each Reolink camera's token, by its address and sign-in. Kept in memory only, never saved. */
    private val reolinkSessions = mutableMapOf<ReolinkSignIn, ReolinkSession>()
    private val reolinkSessionsLock = Mutex()

    suspend fun move(ptz: WebPtz, credentials: Credentials?, velocity: PtzVelocity) {
        val base = ptz.url.trimEnd('/')
        val direction = Direction.of(velocity) ?: return stop(ptz, credentials)
        val speed = max(abs(velocity.pan), max(abs(velocity.tilt), abs(velocity.zoom))).coerceIn(0f, 1f)
        when (ptz.brand) {
            WebPtzBrand.Hikvision -> http.request(
                HttpMethod.Put,
                "$base/ISAPI/PTZCtrl/channels/1/continuous",
                credentials,
                xml(hikvisionMove(velocity.pan.percent, velocity.tilt.percent, velocity.zoom.percent)),
            ).check()
            WebPtzBrand.Dahua -> {
                val code = direction.dahua
                dahuaMoves[base] = code
                // Diagonals take the vertical speed first; the speeds go from 1 to 8.
                val step = (speed * 8).roundToInt().coerceIn(1, 8)
                val (first, second) = if (direction.isDiagonal) step to step else 0 to step
                http.get("$base/cgi-bin/ptz.cgi?action=start&channel=0&code=$code&arg1=$first&arg2=$second&arg3=0", credentials).checkDahua()
            }
            WebPtzBrand.Reolink -> reolink(base, credentials, "PtzCtrl", """{"channel":0,"op":"${direction.reolink}","speed":${(speed * 64).roundToInt().coerceIn(1, 64)}}""")
            WebPtzBrand.Axis -> {
                val command = if (direction.isZoom) {
                    "continuouszoommove=${velocity.zoom.percent}"
                } else {
                    "continuouspantiltmove=${velocity.pan.percent},${velocity.tilt.percent}"
                }
                http.get("$base/axis-cgi/com/ptz.cgi?camera=1&$command", credentials).check()
            }
            WebPtzBrand.Foscam -> foscam(base, credentials, "cmd=${direction.foscam}")
            WebPtzBrand.FoscamLegacy -> foscamLegacy(base, credentials, "decoder_control.cgi?command=${direction.foscamLegacy}")
        }
    }

    suspend fun stop(ptz: WebPtz, credentials: Credentials?) {
        val base = ptz.url.trimEnd('/')
        when (ptz.brand) {
            WebPtzBrand.Hikvision -> http.request(HttpMethod.Put, "$base/ISAPI/PTZCtrl/channels/1/continuous", credentials, xml(hikvisionMove(0, 0, 0))).check()
            WebPtzBrand.Dahua -> {
                val code = dahuaMoves.remove(base) ?: return
                http.get("$base/cgi-bin/ptz.cgi?action=stop&channel=0&code=$code&arg1=0&arg2=0&arg3=0", credentials).checkDahua()
            }
            WebPtzBrand.Reolink -> reolink(base, credentials, "PtzCtrl", """{"channel":0,"op":"Stop"}""")
            WebPtzBrand.Axis -> http.get("$base/axis-cgi/com/ptz.cgi?camera=1&continuouspantiltmove=0,0&continuouszoommove=0", credentials).check()
            WebPtzBrand.Foscam -> {
                foscam(base, credentials, "cmd=ptzStopRun")
                foscam(base, credentials, "cmd=zoomStop")
            }
            WebPtzBrand.FoscamLegacy -> foscamLegacy(base, credentials, "decoder_control.cgi?command=1")
        }
    }

    suspend fun presets(ptz: WebPtz, credentials: Credentials?): List<PtzPreset> {
        val base = ptz.url.trimEnd('/')
        return when (ptz.brand) {
            WebPtzBrand.Hikvision -> {
                val reply = http.get("$base/ISAPI/PTZCtrl/channels/1/presets", credentials).check()
                XmlElement.parse(reply.body).findAll("PTZPreset")
                    .filter { it.find("enabled")?.text != "false" }
                    .mapNotNull { preset ->
                        val id = preset.find("id")?.text ?: return@mapNotNull null
                        PtzPreset(id, preset.find("presetName")?.text?.takeIf { it.isNotBlank() } ?: id)
                    }
            }
            WebPtzBrand.Dahua -> {
                val reply = http.get("$base/cgi-bin/ptz.cgi?action=getPresets&channel=0", credentials).check()
                val fields = keyValues(reply.body)
                fields.keys.filter { it.endsWith(".Index") }.mapNotNull { key ->
                    val id = fields[key] ?: return@mapNotNull null
                    PtzPreset(id, fields[key.removeSuffix(".Index") + ".Name"]?.takeIf { it.isNotBlank() } ?: id)
                }
            }
            WebPtzBrand.Reolink -> {
                val value = reolink(base, credentials, "GetPtzPreset", REOLINK_PRESETS)
                value?.get("PtzPreset")?.jsonArray.orEmpty().mapNotNull { element ->
                    val preset = element.jsonObject
                    if (preset["enable"]?.jsonPrimitive?.intOrNull == 0) return@mapNotNull null
                    val id = preset["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    PtzPreset(id, preset["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: id)
                }
            }
            WebPtzBrand.Axis -> {
                val reply = http.get("$base/axis-cgi/com/ptz.cgi?camera=1&query=presetposcam", credentials).check()
                keyValues(reply.body).mapNotNull { (key, name) ->
                    val number = key.removePrefix("presetposno").takeIf { key.startsWith("presetposno") } ?: return@mapNotNull null
                    PtzPreset(number, name.ifBlank { number })
                }
            }
            WebPtzBrand.Foscam -> {
                val reply = foscam(base, credentials, "cmd=getPTZPresetPointList")
                XmlElement.parse(reply.body).children.filter { it.name.startsWith("point") }
                    .mapNotNull { point -> point.text.takeIf { it.isNotBlank() }?.let { PtzPreset(it, it) } }
            }
            // Its presets have no names, nor any way to ask which are set.
            WebPtzBrand.FoscamLegacy -> emptyList()
        }
    }

    suspend fun goToPreset(ptz: WebPtz, credentials: Credentials?, preset: PtzPreset) {
        val base = ptz.url.trimEnd('/')
        val token = preset.token.encodeURLParameter()
        when (ptz.brand) {
            WebPtzBrand.Hikvision -> http.request(HttpMethod.Put, "$base/ISAPI/PTZCtrl/channels/1/presets/$token/goto", credentials).check()
            WebPtzBrand.Dahua -> http.get("$base/cgi-bin/ptz.cgi?action=start&channel=0&code=GotoPreset&arg1=0&arg2=$token&arg3=0", credentials).checkDahua()
            WebPtzBrand.Reolink -> reolink(base, credentials, "PtzCtrl", """{"channel":0,"op":"ToPos","id":${preset.token.toIntOrNull() ?: 0},"speed":32}""")
            WebPtzBrand.Axis -> http.get("$base/axis-cgi/com/ptz.cgi?camera=1&gotoserverpresetno=$token", credentials).check()
            WebPtzBrand.Foscam -> foscam(base, credentials, "cmd=ptzGotoPresetPoint&name=$token")
            WebPtzBrand.FoscamLegacy -> Unit
        }
    }

    /**
     * Whether [brand]'s web API answers at [base], with these credentials. Those that take the
     * password in the address, or in a sign-in of their own as Reolink does, are asked without it
     * first, and get it only once they've answered as themselves: every brand is tried on the
     * camera at once, mostly over plain HTTP, and an address is sent as it is. The rest sign in
     * only when the camera asks, with Basic or Digest, whichever it asks for first.
     */
    suspend fun answers(brand: WebPtzBrand, base: String, credentials: Credentials?): Boolean = when (brand) {
        WebPtzBrand.Hikvision -> http.get("$base/ISAPI/PTZCtrl/channels/1/capabilities", credentials).let { it.isSuccess && "PTZ" in it.body }
        WebPtzBrand.Dahua -> http.get("$base/cgi-bin/ptz.cgi?action=getCurrentProtocolCaps&channel=0", credentials).let {
            it.isSuccess && "caps." in it.body
        }
        WebPtzBrand.Reolink -> reolinkReply(base, null, "GetPtzPreset", REOLINK_PRESETS).reolinkAnswer("GetPtzPreset") != null &&
            catching { reolink(base, credentials, "GetPtzPreset", REOLINK_PRESETS) }.isSuccess
        WebPtzBrand.Axis -> http.get("$base/axis-cgi/com/ptz.cgi?camera=1&query=position", credentials).let { it.isSuccess && "pan=" in it.body }
        // Refused without the password, it still answers in its own format.
        WebPtzBrand.Foscam -> foscamResult(http.get("$base/cgi-bin/CGIProxy.fcgi?cmd=getPTZSpeed", credentials = null).body) != null &&
            catching { foscam(base, credentials, "cmd=getPTZSpeed") }.isSuccess
        // Signed in only through its challenge here; its commands also take the sign-in in the address.
        WebPtzBrand.FoscamLegacy -> http.get("$base/get_status.cgi", credentials).let { it.isSuccess && "var " in it.body }
    }

    private suspend fun CameraHttpDataSource.get(url: String, credentials: Credentials?) = request(HttpMethod.Get, url, credentials)

    /**
     * Reolink's API: one command, signed in with a token when there are [credentials]; returns the
     * command's value. A token the camera no longer takes, as after it restarts, gets one new
     * sign-in and one more try.
     */
    private suspend fun reolink(base: String, credentials: Credentials?, command: String, param: String): JsonObject? {
        val token = credentials?.let { reolinkToken(base, it, stale = null) }
        var answer = reolinkCommand(base, token, command, param)
        if (token != null && answer.rspCode == REOLINK_LOGIN_FIRST) {
            answer = reolinkCommand(base, reolinkToken(base, credentials, stale = token), command, param)
        }
        if (answer["code"]?.jsonPrimitive?.int != 0) throw WebPtzException(answer["error"]?.toString() ?: "Reolink refused $command")
        return answer["value"] as? JsonObject
    }

    private suspend fun reolinkCommand(base: String, token: String?, command: String, param: String): JsonObject =
        reolinkReply(base, token, command, param).check().reolinkAnswer(command) ?: throw WebPtzException("Not a Reolink answer")

    /** One command to Reolink's API, signed in with [token] when there is one. */
    private suspend fun reolinkReply(base: String, token: String?, command: String, param: String): HttpReply = http.request(
        HttpMethod.Post,
        "$base/api.cgi?cmd=$command${token?.let { "&token=${it.encodeURLParameter()}" }.orEmpty()}",
        credentials = null,
        body = TextContent("""[{"cmd":"$command","action":${if (command.startsWith("Get")) 1 else 0},"param":$param}]""", ContentType.Application.Json),
        // A redirect would carry Login's password with it.
        refusesRedirects = command == "Login",
    )

    /**
     * The camera's token for [credentials], signing in for one when there's none, it has run out, or
     * it is [stale]: the one the camera just turned away. One sign-in at a time for each camera and
     * sign-in, so calls made together share one token rather than each using up one of the camera's
     * few sessions, and a camera that doesn't answer holds up no other.
     */
    private suspend fun reolinkToken(base: String, credentials: Credentials, stale: String?): String {
        val session = reolinkSessionsLock.withLock { reolinkSessions.getOrPut(ReolinkSignIn(base, credentials)) { ReolinkSession() } }
        return session.signingIn.withLock {
            session.token?.takeIf { it.name != stale && it.until?.hasPassedNow() != true }?.let { return@withLock it.name }
            session.token = null
            // JsonPrimitive escapes quotes, backslashes and control characters.
            val login = """{"User":{"userName":${JsonPrimitive(credentials.username)},"password":${JsonPrimitive(credentials.password)}}}"""
            // The password goes in the body only, where the camera's logs of addresses can't keep it.
            val answer = reolinkCommand(base, token = "null", "Login", login)
            // Its own words might quote the password back, so only its code goes in the message.
            if (answer["code"]?.jsonPrimitive?.intOrNull != 0) {
                throw WebPtzException("Reolink refused the sign-in" + answer.rspCode?.let { " ($it)" }.orEmpty())
            }
            val token = (answer["value"] as? JsonObject)?.get("Token") as? JsonObject
            val name = (token?.get("name") as? JsonPrimitive)?.contentOrNull ?: throw WebPtzException("Reolink gave no token")
            // Without a lease, it's good until the camera turns it away. With one, it's let go a little
            // early, so it doesn't run out on its way to the camera.
            val lease = (token["leaseTime"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.seconds
            session.token = ReolinkToken(name, lease?.let { clock.markNow() + it - minOf(1.minutes, it / 2) })
            name
        }
    }

    /** Why Reolink turned a command away, as its `rspCode`. */
    private val JsonObject.rspCode: Int?
        get() = ((this["error"] as? JsonObject)?.get("rspCode") as? JsonPrimitive)?.intOrNull

    /**
     * The answer to [command], refused or not: it names the command and says how it went in `code`,
     * which a request echoed back doesn't. `null` for one that isn't Reolink's.
     */
    private fun HttpReply.reolinkAnswer(command: String): JsonObject? =
        catching { (Json.parseToJsonElement(body) as? JsonArray)?.firstOrNull()?.jsonObject }.getOrNull()
            ?.takeIf { (it["cmd"] as? JsonPrimitive)?.contentOrNull == command && (it["code"] as? JsonPrimitive)?.intOrNull != null }

    /** Foscam HD's API, which takes the sign-in in the URL. */
    private suspend fun foscam(base: String, credentials: Credentials?, command: String): HttpReply {
        val login = "&usr=${credentials?.username.orEmpty().encodeURLParameter()}&pwd=${credentials?.password.orEmpty().encodeURLParameter()}"
        val reply = http.get("$base/cgi-bin/CGIProxy.fcgi?$command$login", credentials = null).check()
        if (foscamResult(reply.body) != 0) throw WebPtzException("Foscam refused $command")
        return reply
    }

    /** How Foscam HD says [body]'s command went, refused or not; `null` for a reply that isn't its own. */
    private fun foscamResult(body: String): Int? =
        catching { XmlElement.parse(body) }.getOrNull()?.takeIf { it.name == "CGI_Result" }?.child("result")?.text?.toIntOrNull()

    private suspend fun foscamLegacy(base: String, credentials: Credentials?, command: String) {
        val login = credentials?.let { "&user=${it.username.encodeURLParameter()}&pwd=${it.password.encodeURLParameter()}" }.orEmpty()
        http.get("$base/$command$login", credentials).check()
    }

    private fun xml(body: String) = TextContent(body, ContentType.Application.Xml)

    private fun HttpReply.check(): HttpReply = if (isSuccess) this else throw WebPtzException("HTTP $status")

    private fun HttpReply.checkDahua() {
        check()
        if (!body.trim().startsWith("OK")) throw WebPtzException(body.trim().take(80))
    }

    private val Float.percent: Int get() = (coerceIn(-1f, 1f) * 100).roundToInt()

    /** One way to go; the APIs other than Hikvision's and Axis's only know these, at one speed. */
    internal enum class Direction(
        val dahua: String,
        val reolink: String,
        val foscam: String,
        /** `decoder_control.cgi`'s command number. */
        val foscamLegacy: Int,
    ) {
        Up("Up", "Up", "ptzMoveUp", 0),
        Down("Down", "Down", "ptzMoveDown", 2),
        Left("Left", "Left", "ptzMoveLeft", 4),
        Right("Right", "Right", "ptzMoveRight", 6),
        UpLeft("LeftUp", "LeftUp", "ptzMoveTopLeft", 90),
        UpRight("RightUp", "RightUp", "ptzMoveTopRight", 91),
        DownLeft("LeftDown", "LeftDown", "ptzMoveBottomLeft", 92),
        DownRight("RightDown", "RightDown", "ptzMoveBottomRight", 93),
        ZoomIn("ZoomTele", "ZoomInc", "zoomIn", 16),
        ZoomOut("ZoomWide", "ZoomDec", "zoomOut", 18),
        ;

        val isDiagonal: Boolean get() = this in setOf(UpLeft, UpRight, DownLeft, DownRight)
        val isZoom: Boolean get() = this == ZoomIn || this == ZoomOut

        companion object {
            private const val DEAD_ZONE = 0.1f

            fun of(velocity: PtzVelocity): Direction? {
                val pan = velocity.pan.sign()
                val tilt = velocity.tilt.sign()
                return when {
                    pan == 0 && tilt == 0 -> when (velocity.zoom.sign()) {
                        1 -> ZoomIn
                        -1 -> ZoomOut
                        else -> null
                    }
                    pan == 0 -> if (tilt > 0) Up else Down
                    tilt == 0 -> if (pan > 0) Right else Left
                    tilt > 0 -> if (pan > 0) UpRight else UpLeft
                    else -> if (pan > 0) DownRight else DownLeft
                }
            }

            private fun Float.sign(): Int = when {
                this > DEAD_ZONE -> 1
                this < -DEAD_ZONE -> -1
                else -> 0
            }
        }
    }

    companion object {
        private const val REOLINK_PRESETS = """{"channel":0}"""

        /** Reolink's "please login first": the token is unknown to the camera, or has run out. */
        private const val REOLINK_LOGIN_FIRST = -6

        internal fun hikvisionMove(pan: Int, tilt: Int, zoom: Int) =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><PTZData><pan>$pan</pan><tilt>$tilt</tilt><zoom>$zoom</zoom></PTZData>"

        /** `key=value` lines, as Dahua and Axis answer. */
        internal fun keyValues(body: String): Map<String, String> = body.lineSequence()
            .map { it.trim() }
            .filter { '=' in it }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
    }
}

/** Which camera and sign-in a token is for. */
private data class ReolinkSignIn(val base: String, val credentials: Credentials) {
    // Credentials print their password.
    override fun toString() = "ReolinkSignIn($base)"
}

/** One camera and sign-in's token, and the lock its sign-ins wait on. */
private class ReolinkSession {
    val signingIn = Mutex()
    var token: ReolinkToken? = null
}

/** A Reolink token, and when to stop using it: `null` for until the camera turns it away. */
private class ReolinkToken(val name: String, val until: TimeMark?)

internal class WebPtzException(message: String) : Exception(message)
