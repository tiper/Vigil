package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PORT
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Starts listening on [port] on every network the device is on, for the stream or the ONVIF service;
 * whoever accepts then says which connections it takes ([accept], for the stream).
 *
 * @throws IOException if something else on the device has the port.
 */
internal fun listenForViewers(port: Int = DEVICE_CAMERA_PORT): ServerSocket = ServerSocket().apply {
    // Changing a setting restarts the stream, on the port it just had.
    reuseAddress = true
    try {
        bind(InetSocketAddress(port))
    } catch (e: IOException) {
        close()
        throw e
    }
}

/**
 * Hands each viewer that connects to [serve], until cancelled; closes the socket.
 *
 * @param isLocal whether an address of this device is on the local network. A viewer that reached
 * the device any other way, over mobile data for one, is turned away.
 */
internal suspend fun ServerSocket.accept(isLocal: (InetAddress) -> Boolean, serve: suspend (RtspTransport) -> Unit) = coroutineScope {
    val viewers = AtomicInteger()
    try {
        while (true) {
            val socket = closingOnCancel(::close) { accept() }
            if (!isLocal(socket.localAddress) || viewers.get() >= MAX_VIEWERS) {
                socket.close()
                continue
            }
            socket.tcpNoDelay = true
            viewers.incrementAndGet()
            // On the threads that block, so that each read and write needn't move there.
            launch(Dispatchers.IO) {
                try {
                    serve(SocketTransport(socket))
                } finally {
                    viewers.decrementAndGet()
                }
            }
        }
    } catch (_: IOException) {
        // Closed.
    } finally {
        close()
    }
}

private class SocketTransport(private val socket: Socket) : RtspTransport {
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()

    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = blocking { input.read(buffer, offset, length) }

    override suspend fun write(bytes: ByteArray) = blocking {
        output.write(bytes)
        output.flush()
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private suspend fun <T> blocking(block: () -> T): T = closingOnCancel(::close) {
        try {
            block()
        } catch (e: IOException) {
            throw RtspException("The viewer is gone (${e.message})")
        }
    }
}

/** Runs a call that blocks on a socket, which only closing the socket ends: that's what cancelling does. */
internal suspend fun <T> closingOnCancel(close: () -> Unit, block: () -> T): T = withContext(Dispatchers.IO) {
    // Right here on the thread, already one that blocks for a viewer's reads and writes.
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { close() }
        continuation.resumeWith(runCatching(block))
    }
}

/** More than a home has screens for, few enough for an old phone. */
private const val MAX_VIEWERS = 8
