package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.data.network.connectFailure
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher

internal class KtorRtspConnector(dispatcher: CoroutineDispatcher) : RtspConnector {
    private val selector by lazy { SelectorManager(dispatcher) }

    override suspend fun connect(host: String, port: Int, secure: Boolean, certificate: String?): RtspTransport = try {
        if (secure) tlsTransport(host, port, certificate) { tcpSocket(host, port) } else tcpSocket(host, port).transport()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // What the platform's sockets say of a camera that isn't there, in words every platform shares.
        val failure = e.connectFailure() ?: FeedFailure.UnknownHost.takeIf { e !is RtspException && !nameResolves(host) }
        throw when (failure) {
            FeedFailure.Refused -> RtspException("$host:$port refused the connection (${e.message})", RtspException.Reason.Refused)
            FeedFailure.UnknownHost -> RtspException("No address for $host (${e::class.simpleName}: ${e.message})", RtspException.Reason.UnknownHost)
            else -> e
        }
    }

    private suspend fun tcpSocket(host: String, port: Int): Socket =
        aSocket(selector).tcp().connect(host, port) { noDelay = true }
}

/** Whether [host] has an address, for sockets whose errors don't say when it hasn't; `true` for those that do. */
internal expect fun nameResolves(host: String): Boolean

/** A connection over TLS, on whatever the platform has for it: [tcp] opens the plain socket under it, if that's any use. */
internal expect suspend fun tlsTransport(host: String, port: Int, certificate: String?, tcp: suspend () -> Socket): RtspTransport

internal fun Socket.transport(): RtspTransport {
    val input = openReadChannel()
    val output = openWriteChannel()
    return object : RtspTransport {
        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            dropping { input.readAvailable(buffer, offset, length) }

        override suspend fun write(bytes: ByteArray) = dropping {
            output.writeFully(bytes)
            output.flush()
        }

        override fun close() = this@transport.close()
    }
}

/**
 * Runs [block], saying of a connection the camera reset what is said of one it closed: Ktor has
 * its own errors for it (`ClosedByteChannelException`, `ClosedWriteChannelException`), which the
 * client wouldn't know for a camera hanging up.
 */
private inline fun <T> dropping(block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: RtspException) {
    throw e
} catch (e: Exception) {
    throw RtspException("The connection dropped (${e::class.simpleName}: ${e.message})")
}
