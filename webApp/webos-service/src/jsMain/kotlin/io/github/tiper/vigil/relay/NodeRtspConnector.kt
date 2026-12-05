package io.github.tiper.vigil.relay

import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

/** RTSP over Node's `net` and `tls` sockets. */
internal object NodeRtspConnector : RtspConnector {
    private val net = require("net")
    private val tls = require("tls")
    private val crypto = require("crypto")

    override suspend fun connect(host: String, port: Int, secure: Boolean, certificate: String?): RtspTransport {
        // The check is below, which can say what the camera showed: nothing is sent before it.
        val socket = if (secure) tls.connect(jsObject("host" to host, "port" to port, "rejectUnauthorized" to false)) else net.connect(port, host)
        socket.setNoDelay(true)
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val connected = CompletableDeferred<Unit>()
        socket.on(if (secure) "secureConnect" else "connect") {
            val shown = if (secure) crypto.createHash("sha256").update(socket.getPeerCertificate().raw).digest("hex") as String else null
            when {
                shown == null || shown == certificate || (certificate == null && socket.authorized as Boolean) -> connected.complete(Unit)
                else -> connected.completeExceptionally(RtspException.untrusted(shown))
            }
        }
        socket.on("data") { chunk: dynamic -> incoming.trySend(bytesOf(chunk)) }
        socket.on("error") { error: dynamic ->
            // Connecting to a name with several addresses fails with an AggregateError and no message.
            val message = (error.message as String?)?.ifEmpty { null } ?: error.code as String? ?: "Connection failed"
            connected.completeExceptionally(RtspException(message, connectReason(error.code as String?)))
            incoming.close(RtspException(message))
        }
        socket.on("close") { incoming.close() }
        try {
            connected.await()
        } catch (e: Throwable) {
            socket.destroy()
            throw e
        }
        return object : RtspTransport {
            private var pending = ByteArray(0)
            private var position = 0

            override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (position == pending.size) {
                    pending = incoming.receiveCatching().let { it.getOrNull() ?: it.exceptionOrNull()?.let { e -> throw e } ?: return -1 }
                    position = 0
                }
                val count = minOf(length, pending.size - position)
                pending.copyInto(buffer, offset, position, position + count)
                position += count
                return count
            }

            override suspend fun write(bytes: ByteArray) {
                socket.write(bufferOf(bytes))
            }

            override fun close() {
                socket.destroy()
            }
        }
    }
}

/** Why Node couldn't connect, from its error code. */
internal fun connectReason(code: String?): RtspException.Reason = when (code) {
    "ECONNREFUSED" -> RtspException.Reason.Refused
    "ENOTFOUND", "EAI_AGAIN" -> RtspException.Reason.UnknownHost
    "ETIMEDOUT", "EHOSTUNREACH", "ENETUNREACH", "EHOSTDOWN" -> RtspException.Reason.Unreachable
    else -> RtspException.Reason.Dropped
}
