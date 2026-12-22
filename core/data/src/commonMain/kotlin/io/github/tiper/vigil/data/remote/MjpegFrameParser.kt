package io.github.tiper.vigil.data.remote

/**
 * Extracts JPEG images from an MJPEG byte stream by scanning for the SOI (`FF D8`) and EOI
 * (`FF D9`) markers. Multipart boundaries and part headers are skipped as noise, which copes with
 * the many cameras that send malformed `multipart/x-mixed-replace` responses.
 *
 * Not thread-safe; use one instance per stream.
 */
internal class MjpegFrameParser(private val maxFrameBytes: Int = MAX_FRAME_BYTES) {
    private var buffer = ByteArray(64 * 1024)
    private var size = 0
    private var frameStart = -1
    private var scanFrom = 0

    fun feed(chunk: ByteArray, length: Int = chunk.size): List<ByteArray> {
        append(chunk, length)
        val frames = mutableListOf<ByteArray>()
        while (true) {
            if (frameStart < 0) {
                val soi = indexOfMarker(SOI, scanFrom)
                if (soi < 0) {
                    // Keep the last byte: it may be the first half of a marker split across chunks.
                    scanFrom = maxOf(0, size - 1)
                    break
                }
                frameStart = soi
                scanFrom = soi + 2
            }
            val eoi = indexOfMarker(EOI, scanFrom)
            if (eoi < 0) {
                scanFrom = maxOf(frameStart + 2, size - 1)
                if (size - frameStart > maxFrameBytes) reset()
                break
            }
            if (eoi + 2 - frameStart <= maxFrameBytes) frames += buffer.copyOfRange(frameStart, eoi + 2)
            frameStart = -1
            scanFrom = eoi + 2
        }
        compact()
        return frames
    }

    private fun append(chunk: ByteArray, length: Int) {
        if (size + length > buffer.size) {
            buffer = buffer.copyOf(maxOf(buffer.size * 2, size + length))
        }
        chunk.copyInto(buffer, size, 0, length)
        size += length
    }

    private fun indexOfMarker(marker: Byte, from: Int): Int {
        for (i in from until size - 1) {
            if (buffer[i] == MARKER_PREFIX && buffer[i + 1] == marker) return i
        }
        return -1
    }

    private fun compact() {
        val keepFrom = if (frameStart >= 0) frameStart else scanFrom
        if (keepFrom == 0) return
        buffer.copyInto(buffer, 0, keepFrom, size)
        size -= keepFrom
        scanFrom -= keepFrom
        if (frameStart >= 0) frameStart -= keepFrom
    }

    private fun reset() {
        size = 0
        frameStart = -1
        scanFrom = 0
    }

    companion object {
        /** The largest JPEG kept, from a stream or a still: well past a 4K camera's best. */
        const val MAX_FRAME_BYTES = 8 * 1024 * 1024
        private const val MARKER_PREFIX = 0xFF.toByte()
        private const val SOI = 0xD8.toByte()
        private const val EOI = 0xD9.toByte()
    }
}
