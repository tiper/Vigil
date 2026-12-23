package io.github.tiper.vigil.relay

import io.github.tiper.vigil.domain.usecase.PictureShift
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * On a TV, the native app's service: it runs sync for the app ([TvSync]) over Luna.
 * - `start`, subscribed, with a [TvStart]: starts sync and answers with its state whenever it
 *   changes. While the app keeps this subscription open, webOS keeps the service running.
 * - `wait`, `stopWaiting`: shows or hides the code another device pairs the TV with.
 * - `leave`: stops syncing.
 * - `turn`, with a `camera` and how far (`x`, `y`, as fractions of it) its picture is to move:
 *   answers once the camera has. Turns made one after another stay in order.
 *
 * Only the app may call: its cameras' passwords go through here. The bus names the native app only
 * when it registers under the app's id, which webOS has usually taken for the app's process
 * already; otherwise each call carries the app's `callerKey`, from storage only the app can read.
 * The first one the service hears holds until it stops, and the app's own first call is what
 * starts it.
 *
 * Outside webOS it's the RTSP relay for browsers ([Relay]): `node service.js [port] [address] [origin…]`
 * (default 8555, and only this machine: it passes the requests of anyone who can reach it to cameras).
 * It answers Vigil pages served from this machine, and those from each origin given.
 */
fun main() {
    val service = webOsService()
    if (service == null) {
        val port = (js("process.argv[2]") as String?)?.toIntOrNull() ?: 8555
        val address = js("process.argv[3]") as String? ?: "127.0.0.1"
        val origins = PageOrigins((js("process.argv.slice(4)") as Array<String>).asList())
        Relay(origins) { println(it) }.listen(port, address) { println("RTSP relay on http://$address:$it/stream") }
        return
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sync = TvSync(scope)
    val ptz = TvPtz(sync::camera)
    val json = Json { ignoreUnknownKeys = true }
    val subscribers = LinkedHashMap<String, dynamic>()
    var latest: dynamic = null
    scope.launch {
        sync.state.collect { state ->
            latest = js("JSON").parse(state.toString())
            latest.returnValue = true
            latest.subscribed = true
            for (message in subscribers.values) message.respond(latest)
        }
    }

    var callerKey: String? = null
    fun isApp(message: dynamic): Boolean {
        if (message.sender == APP_ID) return true
        val key = message.payload?.callerKey as? String ?: return false
        if (key.length < MIN_KEY_LENGTH) return false
        if (callerKey == null) callerKey = key
        return key == callerKey
    }

    fun register(method: String, handle: (dynamic) -> Unit) {
        service.register(method, { message: dynamic ->
            if (!isApp(message)) {
                message.respond(jsObject("returnValue" to false, "errorText" to "Only $APP_ID may call this service"))
            } else {
                try {
                    handle(message)
                } catch (e: Throwable) {
                    message.respond(jsObject("returnValue" to false, "errorText" to (e.message ?: e.toString())))
                }
            }
        }, { message: dynamic -> subscribers.remove(message.uniqueToken as String) })
    }

    register("start") { message ->
        sync.start(json.decodeFromString(TvStart.serializer(), js("JSON").stringify(message.payload) as String))
        if (message.isSubscription == true) {
            subscribers[message.uniqueToken as String] = message
            if (latest != null) message.respond(latest)
        } else {
            message.respond(jsObject("returnValue" to true))
        }
    }
    register("wait") { message -> sync.wait(); message.respond(jsObject("returnValue" to true)) }
    register("stopWaiting") { message -> sync.stopWaiting(); message.respond(jsObject("returnValue" to true)) }
    register("turn") { message ->
        scope.launch {
            val reply = runCatching { ptz.turn(message.payload.camera as String, PictureShift(message.payload.x as Float, message.payload.y as Float)) }
            message.respond(reply.fold({ jsObject("returnValue" to true) }, { jsObject("returnValue" to false, "errorText" to (it.message ?: it.toString())) }))
        }
    }
    register("leave") { message -> sync.leave(); message.respond(jsObject("returnValue" to true)) }
    register("remove") { message -> sync.remove(message.payload.camera as String); message.respond(jsObject("returnValue" to true)) }
}

private const val APP_ID = "io.github.tiper.vigil"

private const val MIN_KEY_LENGTH = 32

/** The `webos-service` module, present only on the TV. */
private fun webOsService(): dynamic = try {
    val Service = require("webos-service")
    js("new Service('io.github.tiper.vigil.service')")
} catch (e: Throwable) {
    null
}
