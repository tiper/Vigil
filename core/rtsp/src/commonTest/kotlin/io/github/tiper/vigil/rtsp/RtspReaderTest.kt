package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

class RtspReaderTest {
    /** Hands out [bytes] a few at a time, as a network does. */
    private class Bytes(private val bytes: ByteArray, private val chunk: Int = 7) : RtspTransport {
        private var at = 0

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (at == bytes.size) return -1
            val count = minOf(length, chunk, bytes.size - at)
            bytes.copyInto(buffer, offset, at, at + count)
            at += count
            return count
        }

        override suspend fun write(bytes: ByteArray) = Unit

        override fun close() = Unit
    }

    private fun reader(text: String) = RtspReader(Bytes(text.encodeToByteArray()), 1.seconds)

    @Test
    fun readsAResponseAndItsBody() = runTest {
        val response = assertIs<RtspMessage.Response>(reader("RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Length: 5\r\n\r\nhello").next())
        assertEquals(200, response.status)
        assertEquals("1", response.header("cseq"))
        assertEquals("hello", response.body)
    }

    @Test
    fun readsPacketsBetweenResponses() = runTest {
        val packet = byteArrayOf('$'.code.toByte(), 2, 0, 3, 1, 2, 3)
        val reader = RtspReader(Bytes(packet + "RTSP/1.0 200 OK\r\n\r\n".encodeToByteArray()), 1.seconds)
        val interleaved = assertIs<RtspMessage.Interleaved>(reader.next())
        assertEquals(2, interleaved.channel)
        assertContentEquals(byteArrayOf(1, 2, 3), interleaved.buffer.copyOfRange(interleaved.offset, interleaved.offset + interleaved.length))
        assertIs<RtspMessage.Response>(reader.next())
    }

    @Test
    fun camerasDoNotChooseHowMuchMemoryABodyTakes() = runTest {
        for (length in listOf("2000000000", "-1")) {
            assertFailsWith<RtspException> { reader("RTSP/1.0 200 OK\r\nContent-Length: $length\r\n\r\nx").next() }
        }
    }

    @Test
    fun aWatchdogEndsAReadThatWaitsTooLong() = runTest {
        val silent = object : RtspTransport {
            val closed = CompletableDeferred<Unit>()

            override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                closed.await()
                return -1
            }

            override suspend fun write(bytes: ByteArray) = Unit

            override fun close() {
                closed.complete(Unit)
            }
        }
        val reader = RtspReader(silent, 10.seconds, testTimeSource)
        backgroundScope.launch {
            try {
                reader.watch()
            } catch (_: RtspException) {
                // What the read fails with too.
            }
        }
        // Quiet for a while first: the time counts from the read, not from the watchdog.
        delay(3.seconds)
        val error = assertFailsWith<RtspException> { reader.next() }
        assertEquals(RtspException.Reason.Unreachable, error.reason)
        assertEquals(13_000, currentTime)
        // Closing the connection is what ended it.
        assertTrue(silent.closed.isCompleted)
    }

    @Test
    fun endlessHeadersAreRefused() = runTest {
        assertFailsWith<RtspException> { reader("RTSP/1.0 200 OK\r\n" + "X: y\r\n".repeat(20_000)).next() }
    }
}
