package io.github.tiper.vigil.relay

import io.github.tiper.vigil.sync.SyncChannel
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.promise

@OptIn(DelicateCoroutinesApi::class)
class FramedSocketTest {
    /** A socket that hands on the chunks the test gives it. */
    private val socket: dynamic = js("new (require('stream').PassThrough)()")
    private var destroyed = false

    private fun open(): SyncChannel {
        socket.setNoDelay = { _: Boolean -> }
        socket.destroy = {
            destroyed = true
            socket.emit("close")
        }
        return NodeSyncNetwork.FramedSocket(socket)
    }

    private fun receive(chunk: ByteArray) {
        socket.emit("data", bufferOf(chunk))
    }

    private fun length(size: Int) = byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())

    private fun framed(frame: ByteArray) = length(frame.size) + frame

    private fun test(block: suspend () -> Unit): Promise<Unit> = GlobalScope.promise { block() }

    @Test
    fun readsFramesHoweverTheyAreSplit() = test {
        val channel = open()
        val frames = listOf(byteArrayOf(1, 2, 3), byteArrayOf(), ByteArray(300) { it.toByte() }, byteArrayOf(-1))
        val sent = frames.fold(ByteArray(0)) { all, frame -> all + framed(frame) }
        for (size in listOf(1, 2, 3, 5, 7, 64, sent.size)) {
            for (start in sent.indices step size) receive(sent.copyOfRange(start, minOf(start + size, sent.size)))
            for (frame in frames) assertContentEquals(frame, channel.read(), "in chunks of $size")
        }
    }

    @Test
    fun closesOnAFirstFrameThatIsTooBigForAGreeting() = test {
        val channel = open()
        receive(length(SyncChannel.MAX_FIRST_FRAME + 1))

        assertTrue(destroyed)
        assertEquals(null, channel.read())
    }

    @Test
    fun closesOnAFrameThatIsTooBigAfterThoseBeforeIt() = test {
        val channel = open()
        receive(framed(byteArrayOf(1)) + length(SyncChannel.MAX_FRAME))
        assertEquals(false, destroyed)
        receive(ByteArray(SyncChannel.MAX_FRAME) + framed(byteArrayOf(7)) + length(SyncChannel.MAX_FRAME + 1))

        assertTrue(destroyed)
        assertContentEquals(byteArrayOf(1), channel.read())
        assertEquals(SyncChannel.MAX_FRAME, channel.read()?.size)
        assertContentEquals(byteArrayOf(7), channel.read())
        assertEquals(null, channel.read())
    }

    @Test
    fun takesNoMoreFromTheSocketThanIsRead() = test {
        val frames = List(100) { ByteArray(10_000) { _ -> it.toByte() } }
        val channel = open()
        var taken = 0
        socket.on("data") { _: dynamic -> taken++ }
        // Each write comes out as one chunk.
        for (frame in frames) socket.write(bufferOf(framed(frame)))
        delay(50.milliseconds)
        assertEquals(1, taken)

        frames.forEachIndexed { index, frame ->
            assertContentEquals(frame, channel.read())
            assertTrue(taken <= index + 1, "$taken chunks taken for ${index + 1} frames read")
        }
    }

    @Test
    fun readsWhatCameBeforeTheSenderLeft() = test {
        val channel = open()
        socket.write(bufferOf(framed(byteArrayOf(1))))
        socket.end(bufferOf(framed(byteArrayOf(2))))
        delay(50.milliseconds)

        assertContentEquals(byteArrayOf(1), channel.read())
        assertContentEquals(byteArrayOf(2), channel.read())
        assertEquals(null, channel.read())
    }

    @Test
    fun manySmallFramesInOneChunkAreCopiedOnce() {
        val chunk = ByteArray(FRAMES * 5) { if (it % 5 == 3) 1 else 0 }

        val allocated = bytesAllocated {
            open()
            receive(chunk)
        }

        assertTrue(allocated <= chunk.size * 4, "$allocated bytes for a chunk of ${chunk.size}")
    }

    @Test
    fun aFrameInManySmallChunksIsCopiedAFewTimes() {
        val sent = framed(ByteArray(CHUNKS * 16))
        val chunks = sent.asList().chunked(16) { it.toByteArray() }

        val allocated = bytesAllocated {
            open()
            chunks.forEach(::receive)
        }

        assertTrue(allocated <= sent.size * 8, "$allocated bytes for a frame of ${sent.size}")
    }

    /**
     * The bytes of the arrays made while [block] runs, the copies made of them included: the work
     * done, without a clock. The socket must be opened in [block], or its first array isn't counted
     * and neither are its copies.
     */
    private fun bytesAllocated(block: () -> Unit): Int {
        val global = js("globalThis")
        val original = global.Int8Array
        val counted = js("({ bytes: 0 })")
        global.Int8Array = js(
            """(function (Original, counted) {
                return class Int8Array extends Original {
                    constructor(...args) {
                        super(...args);
                        // A view on a buffer copies nothing.
                        if (!(args[0] instanceof ArrayBuffer)) counted.bytes += this.length;
                    }
                    static get [Symbol.species]() { return Int8Array; }
                };
            })""",
        )(original, counted)
        try {
            block()
        } finally {
            global.Int8Array = original
        }
        return counted.bytes as Int
    }

    private companion object {
        const val FRAMES = 2_000
        const val CHUNKS = 2_000
    }
}
