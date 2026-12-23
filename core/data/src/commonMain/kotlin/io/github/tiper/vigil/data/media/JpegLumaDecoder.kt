package io.github.tiper.vigil.data.media

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.service.LumaDecoder

/**
 * Reads the average brightness of every 8×8 luma block of a baseline JPEG, without a full
 * decode.
 *
 * A block's DC coefficient is its average, so it's enough to walk the Huffman-coded data and
 * keep the luma DCs; no inverse DCT, colour conversion or upsampling. That gives a 1/8-scale
 * greyscale image for motion detection at a fraction of the cost of decoding, in plain Kotlin on
 * every platform. Progressive and arithmetic-coded JPEGs, which cameras don't send, return `null`.
 */
@Inject
@ContributesBinding(AppScope::class)
internal class JpegLumaDecoder : LumaDecoder {
    override fun decode(jpeg: ByteArray): LumaFrame? =
        try {
            DcDecoder(jpeg).decode()
        } catch (_: IndexOutOfBoundsException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
}

private class DcDecoder(private val data: ByteArray) {
    private class Component(val id: Int, val h: Int, val v: Int, val quantTable: Int) {
        var dcTable = 0
        var acTable = 0
        var prediction = 0
    }

    /**
     * Canonical Huffman table (JPEG spec F.2.2.3). Codes of up to [LOOKAHEAD] bits, nearly all of
     * them in practice, are looked up from that many bits at once; longer ones are read bit by bit.
     */
    private class Huffman(counts: IntArray, val values: IntArray) {
        val maxCode = IntArray(17) { -1 }
        val minCode = IntArray(17)
        val valueOffset = IntArray(17)

        /** For each [LOOKAHEAD] bits, the length of the code they start with shl 8, or its value; 0 for a longer code. */
        val lookup = IntArray(1 shl LOOKAHEAD)

        init {
            var code = 0
            var k = 0
            for (length in 1..16) {
                val count = counts[length - 1]
                valueOffset[length] = k
                minCode[length] = code
                if (count > 0) maxCode[length] = code + count - 1
                if (length <= LOOKAHEAD) {
                    for (i in 0 until count) {
                        val first = (code + i) shl (LOOKAHEAD - length)
                        lookup.fill((length shl 8) or values[k + i], first, first + (1 shl (LOOKAHEAD - length)))
                    }
                }
                code = (code + count) shl 1
                k += count
            }
        }
    }

    private val dcQuant = IntArray(4) { 1 }
    private val dcTables = arrayOfNulls<Huffman>(4)
    private val acTables = arrayOfNulls<Huffman>(4)
    private var components = emptyList<Component>()
    private var width = 0
    private var height = 0
    private var restartInterval = 0

    fun decode(): LumaFrame? {
        if (u8(0) != 0xFF || u8(1) != 0xD8) return null
        var pos = 2
        while (pos + 4 <= data.size) {
            check(u8(pos) == 0xFF) { "Expected a marker" }
            val marker = u8(pos + 1)
            when {
                marker == 0xFF -> { pos++; continue } // fill byte
                marker == 0x01 || marker in 0xD0..0xD8 -> { pos += 2; continue } // no length
                marker == 0xD9 -> return null
            }
            val length = u16(pos + 2)
            val segment = pos + 4
            when (marker) {
                0xDB -> readQuantTables(segment, segment + length - 2)
                0xC4 -> readHuffmanTables(segment, segment + length - 2)
                0xC0, 0xC1 -> readFrame(segment)
                0xDD -> restartInterval = u16(segment)
                0xDA -> return readScan(segment, pos + 2 + length)
                // Progressive, lossless or arithmetic coding.
                in 0xC2..0xCF -> return null
            }
            pos += 2 + length
        }
        return null
    }

    private fun readQuantTables(start: Int, end: Int) {
        var p = start
        while (p < end) {
            val precision = u8(p) shr 4
            val id = u8(p) and 0x0F
            // The DC coefficient comes first in zig-zag order.
            dcQuant[id] = if (precision == 0) u8(p + 1) else u16(p + 1)
            p += 1 + 64 * (precision + 1)
        }
    }

    private fun readHuffmanTables(start: Int, end: Int) {
        var p = start
        while (p < end) {
            val tableClass = u8(p) shr 4
            val id = u8(p) and 0x0F
            val counts = IntArray(16) { u8(p + 1 + it) }
            val total = counts.sum()
            val values = IntArray(total) { u8(p + 17 + it) }
            val table = Huffman(counts, values)
            if (tableClass == 0) dcTables[id] = table else acTables[id] = table
            p += 17 + total
        }
    }

    private fun readFrame(p: Int) {
        height = u16(p + 1)
        width = u16(p + 3)
        components = List(u8(p + 5)) { i ->
            val c = p + 6 + i * 3
            Component(id = u8(c), h = u8(c + 1) shr 4, v = u8(c + 1) and 0x0F, quantTable = u8(c + 2))
        }
    }

    private fun readScan(p: Int, dataStart: Int): LumaFrame? {
        // Bigger than any camera's. One claiming 65535×65535 would take a grid of 270 MB and decode
        // millions of blocks the file doesn't have.
        if (width == 0 || width.toLong() * height > MAX_PIXELS || components.isEmpty()) return null
        val scan = List(u8(p)) { i ->
            val selector = p + 1 + i * 2
            components.first { it.id == u8(selector) }.apply {
                dcTable = u8(selector + 1) shr 4
                acTable = u8(selector + 1) and 0x0F
            }
        }
        val luma = components.first()
        if (luma !in scan) return null
        // The limits the standard sets: past them a picture under MAX_PIXELS could still take
        // hundreds of millions of blocks, and no sampling at all divides by zero.
        if (scan.size > 4 || components.any { it.h !in 1..4 || it.v !in 1..4 }) return null
        if (scan.size > 1 && scan.sumOf { it.h * it.v } > 10) return null
        val maxH = components.maxOf { it.h }
        val maxV = components.maxOf { it.v }

        // A single-component scan isn't interleaved: each block is its own MCU.
        val interleaved = scan.size > 1
        val blocksX = if (interleaved) ceilDiv(width, 8 * maxH) * luma.h else ceilDiv(ceilDiv(width * luma.h, maxH), 8)
        val blocksY = if (interleaved) ceilDiv(height, 8 * maxV) * luma.v else ceilDiv(ceilDiv(height * luma.v, maxV), 8)
        val mcusX = if (interleaved) ceilDiv(width, 8 * maxH) else blocksX
        val mcusY = if (interleaved) ceilDiv(height, 8 * maxV) else blocksY
        val grid = IntArray(blocksX * blocksY)

        position = dataStart
        val quant = dcQuant[luma.quantTable]
        for (mcu in 0 until mcusX * mcusY) {
            if (restartInterval > 0 && mcu > 0 && mcu % restartInterval == 0) restart(scan)
            val mcuX = mcu % mcusX
            val mcuY = mcu / mcusX
            for (component in scan) {
                val h = if (interleaved) component.h else 1
                val v = if (interleaved) component.v else 1
                for (by in 0 until v) for (bx in 0 until h) {
                    val dc = decodeBlock(component)
                    if (component === luma) {
                        // Dequantised DC is 8× the block's mean, offset by -128.
                        grid[(mcuY * v + by) * blocksX + mcuX * h + bx] = (dc * quant / 8 + 128).coerceIn(0, 255)
                    }
                }
            }
        }
        // Drop the padding blocks past the image edge.
        val visibleX = ceilDiv(ceilDiv(width * luma.h, maxH), 8).coerceAtMost(blocksX)
        val visibleY = ceilDiv(ceilDiv(height * luma.v, maxV), 8).coerceAtMost(blocksY)
        return LumaFrame(visibleX, visibleY, IntArray(visibleX * visibleY) { grid[(it / visibleX) * blocksX + it % visibleX] })
    }

    /** Decodes one block's coefficients and returns its DC value (still quantised). */
    private fun decodeBlock(component: Component): Int {
        val dcTable = checkNotNull(dcTables[component.dcTable]) { "Missing DC table" }
        val acTable = checkNotNull(acTables[component.acTable]) { "Missing AC table" }
        component.prediction += receiveExtend(decodeSymbol(dcTable))
        var k = 1
        while (k < 64) {
            val symbol = decodeSymbol(acTable)
            val run = symbol shr 4
            val size = symbol and 0x0F
            if (size == 0) {
                if (run != 15) break // end of block
                k += 16
            } else {
                k += run
                skipBits(size)
                k++
            }
        }
        return component.prediction
    }

    // Entropy-coded data, read MSB first, with 0xFF00 stuffing undone. The low bitsLeft bits of
    // bitBuffer are the next ones to read.
    private var position = 0
    private var bitBuffer = 0
    private var bitsLeft = 0
    private var atMarker = false

    /** Tops the buffer up to more than 24 bits, enough for any code or value. */
    private fun fill() {
        while (bitsLeft <= 24) {
            bitBuffer = (bitBuffer shl 8) or nextByte()
            bitsLeft += 8
        }
    }

    private fun nextByte(): Int {
        // Past the data, or at a marker: pad with zeros, as decoders do.
        if (atMarker || position >= data.size) return 0
        val b = u8(position)
        if (b == 0xFF) {
            if (position + 1 < data.size && u8(position + 1) == 0x00) {
                position += 2
                return 0xFF
            }
            atMarker = true
            return 0
        }
        position++
        return b
    }

    /** The next [count] bits, up to 16, as a number. */
    private fun bits(count: Int): Int {
        if (bitsLeft < count) fill()
        bitsLeft -= count
        return (bitBuffer ushr bitsLeft) and ((1 shl count) - 1)
    }

    private fun skipBits(count: Int) {
        bits(count)
    }

    private fun receiveExtend(size: Int): Int {
        if (size == 0) return 0
        val value = bits(size)
        return if (value < (1 shl (size - 1))) value - (1 shl size) + 1 else value
    }

    private fun decodeSymbol(table: Huffman): Int {
        if (bitsLeft < LOOKAHEAD) fill()
        val entry = table.lookup[(bitBuffer ushr (bitsLeft - LOOKAHEAD)) and ((1 shl LOOKAHEAD) - 1)]
        if (entry != 0) {
            bitsLeft -= entry ushr 8
            return entry and 0xFF
        }
        var code = bits(LOOKAHEAD)
        for (length in LOOKAHEAD + 1..16) {
            code = (code shl 1) or bits(1)
            if (code <= table.maxCode[length]) return table.values[table.valueOffset[length] + code - table.minCode[length]]
        }
        error("Bad Huffman code")
    }

    /** Skips to just past the next RSTn marker and resets the DC predictions. */
    private fun restart(scan: List<Component>) {
        bitsLeft = 0
        bitBuffer = 0
        atMarker = false
        while (position + 1 < data.size && !(u8(position) == 0xFF && u8(position + 1) in 0xD0..0xD7)) position++
        position += 2
        scan.forEach { it.prediction = 0 }
    }

    private fun u8(index: Int) = data[index].toInt() and 0xFF

    private fun u16(index: Int) = (u8(index) shl 8) or u8(index + 1)

    private fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b

    private companion object {
        /** Bits looked at at once to find a Huffman code. */
        const val LOOKAHEAD = 9

        /** 8K and then some: no camera sends more. */
        const val MAX_PIXELS = 8192L * 8192
    }
}
