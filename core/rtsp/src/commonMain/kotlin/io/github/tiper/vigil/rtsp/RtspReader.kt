package io.github.tiper.vigil.rtsp

import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** What the camera sends on the RTSP connection: responses, and RTP/RTCP packets interleaved with them. */
internal sealed interface RtspMessage {
    class Response(val status: Int, val reason: String, val headers: List<Pair<String, String>>, val body: String) : RtspMessage {
        fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

        fun headers(name: String): List<String> = headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
    }

    /** A packet at [offset] of [buffer], the reader's own: only good until its next [RtspReader.next]. */
    class Interleaved(val channel: Int, val buffer: ByteArray, val offset: Int, val length: Int) : RtspMessage

    /**
     * A request. From a camera (some send ANNOUNCE or SET_PARAMETER), Vigil doesn't act on it; from
     * a viewer, it's what [RtspServer] answers.
     */
    class Request(val method: String, val uri: String, val headers: List<Pair<String, String>>, val body: String = "") : RtspMessage {
        fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    }
}

/**
 * Reads [RtspMessage]s; fails if the other side sends nothing for [timeout]. Each read is timed on
 * its own, unless [watch] runs alongside: then one watchdog times them all, which costs nothing per
 * read, for a stream's many.
 *
 * @param clock what tells how long a read has taken; tests pass their own.
 */
internal class RtspReader(
    private val transport: RtspTransport,
    private val timeout: Duration,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private var buffer = ByteArray(64 * 1024)
    private var start = 0
    private var end = 0
    private val opened = clock.markNow()

    /** Whether [watch] times the reads. */
    @Volatile
    private var watched = false

    /** When the read under way began, in nanoseconds since [opened]; [IDLE] between reads. */
    @Volatile
    private var readingSince = IDLE

    /** Whether [watch] closed the connection, which is why a read ends. */
    @Volatile
    private var timedOut = false

    /**
     * Times the reads until cancelled: once one has waited [timeout], closes the connection, which
     * is what ends it, and fails.
     */
    suspend fun watch(): Nothing {
        watched = true
        try {
            while (true) {
                val since = readingSince
                // One that starts while this waits is looked at again with its own time still to run.
                val left = if (since == IDLE) timeout else timeout - (opened.elapsedNow().inWholeNanoseconds - since).nanoseconds
                if (left > Duration.ZERO) {
                    delay(left)
                } else if (readingSince == since) {
                    timedOut = true
                    transport.close()
                    throw stoppedResponding()
                }
            }
        } finally {
            watched = false
        }
    }

    suspend fun next(): RtspMessage {
        ensure(1)
        if (buffer[start] == '$'.code.toByte()) {
            ensure(4)
            val channel = buffer[start + 1].toInt() and 0xFF
            val length = buffer.u16(start + 2)
            ensure(4 + length)
            start += 4 + length
            return RtspMessage.Interleaved(channel, buffer, start - length, length)
        }
        val headerEnd = headerEnd()
        val head = buffer.decodeToString(start, headerEnd)
        start = headerEnd + 4
        val lines = head.split("\r\n")
        val headers = lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) null else line.substring(0, colon).trim() to line.substring(colon + 1).trim()
        }
        val length = headers.firstOrNull { it.first.equals("Content-Length", ignoreCase = true) }?.second?.toIntOrNull() ?: 0
        // Whatever the camera claims, it doesn't get to decide how much memory this takes.
        if (length !in 0..MAX_BODY) throw RtspException("Malformed response from the camera")
        ensure(length)
        val body = buffer.decodeToString(start, start + length)
        start += length
        val status = STATUS_LINE.find(lines.first())
            ?: return lines.first().split(' ').let { RtspMessage.Request(it[0], it.getOrElse(1) { "" }, headers, body) }
        return RtspMessage.Response(status.groupValues[1].toInt(), status.groupValues[2], headers, body)
    }

    /** Index of the blank line ending the headers, reading more as needed. */
    private suspend fun headerEnd(): Int {
        var from = start
        while (true) {
            for (i in from..end - 4) {
                if (buffer[i] == CR && buffer[i + 1] == LF && buffer[i + 2] == CR && buffer[i + 3] == LF) return i
            }
            if (end - start > MAX_HEADER) throw RtspException("Malformed response from the camera")
            from = maxOf(start, end - 3)
            val before = start
            ensure(end - start + 1)
            from -= before - start
        }
    }

    /** Makes sure [count] bytes are buffered from [start]. */
    private suspend fun ensure(count: Int) {
        if (end - start >= count) return
        if (start + count > buffer.size) {
            if (count > buffer.size) buffer = buffer.copyOf(maxOf(count, buffer.size * 2))
            buffer.copyInto(buffer, 0, start, end)
            end -= start
            start = 0
        }
        while (end - start < count) {
            val read = if (watched) watchedRead() else withTimeoutOrNull(timeout) { transport.read(buffer, end, buffer.size - end) } ?: throw stoppedResponding()
            if (read < 0) throw if (timedOut) stoppedResponding() else RtspException("The camera closed the connection")
            end += read
        }
    }

    /** A read [watch] times; one it ended, however the platform says so, is put down to silence. */
    private suspend fun watchedRead(): Int {
        readingSince = opened.elapsedNow().inWholeNanoseconds
        try {
            return transport.read(buffer, end, buffer.size - end)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw if (timedOut) stoppedResponding() else e
        } finally {
            readingSince = IDLE
        }
    }

    private fun stoppedResponding() = RtspException("The camera stopped responding", RtspException.Reason.Unreachable)

    private companion object {
        /** No read under way. */
        const val IDLE = -1L
        const val CR = '\r'.code.toByte()
        const val LF = '\n'.code.toByte()
        const val MAX_HEADER = 32 * 1024
        const val MAX_BODY = 1024 * 1024
        val STATUS_LINE = Regex("^RTSP/1\\.0 (\\d{3}) ?(.*)$")
    }
}
