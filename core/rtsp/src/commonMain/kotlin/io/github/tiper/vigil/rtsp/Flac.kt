package io.github.tiper.vigil.rtsp

import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/**
 * Uncompressed ("verbatim") FLAC: 16-bit PCM wrapped as FLAC frames, which browsers play from
 * MP4 through Media Source Extensions where they won't play raw PCM. No encoder needed.
 */
internal object Flac {
    /** The STREAMINFO metadata block, flagged as the last one, for a `dfLa` box. */
    fun streamInfo(sampleRate: Int, channels: Int): ByteArray = Buffer().apply {
        writeByte(0x80.toByte()) // last metadata block, type 0 (STREAMINFO)
        writeU24(34)
        writeShort(MIN_BLOCK.toShort())
        writeShort(MAX_BLOCK.toShort())
        writeU24(0) // smallest and largest frame: unknown
        writeU24(0)
        writeLong((sampleRate.toLong() shl 44) or ((channels - 1).toLong() shl 41) or (15L shl 36)) // 16 bits, length unknown
        write(ByteArray(16)) // no MD5
    }.readByteArray()

    /** One frame holding [pcm] (16-bit little-endian, channels interleaved), its first sample being [firstSample]. */
    fun frame(pcm: ByteArray, sampleRate: Int, channels: Int, firstSample: Long): ByteArray {
        val samples = pcm.size / (2 * channels)
        val header = Buffer().apply {
            writeShort(0xFFF9.toShort()) // sync, variable block size: frames are numbered by sample
            writeByte(((0b0111 shl 4) or rateCode(sampleRate)).toByte()) // block size at the end of the header
            writeByte((((channels - 1) shl 4) or 0b1000).toByte()) // independent channels, 16 bits
            write(utf8(firstSample))
            writeShort((samples - 1).toShort())
        }.readByteArray()
        val frame = Buffer().apply {
            write(header)
            writeByte(crc8(header).toByte())
            for (channel in 0 until channels) {
                writeByte(0x02) // verbatim subframe
                for (i in 0 until samples) {
                    val at = (i * channels + channel) * 2
                    writeByte(pcm[at + 1])
                    writeByte(pcm[at])
                }
            }
        }.readByteArray()
        return frame + crc16(frame).let { byteArrayOf((it shr 8).toByte(), it.toByte()) }
    }

    fun samples(pcm: ByteArray, channels: Int): Int = pcm.size / (2 * channels)

    private fun rateCode(rate: Int): Int = when (rate) {
        8000 -> 0b0100
        16000 -> 0b0101
        22050 -> 0b0110
        24000 -> 0b0111
        32000 -> 0b1000
        44100 -> 0b1001
        48000 -> 0b1010
        else -> 0 // as STREAMINFO says
    }

    /** FLAC's "UTF-8" coding of numbers up to 36 bits. */
    private fun utf8(value: Long): ByteArray {
        if (value < 0x80) return byteArrayOf(value.toByte())
        val continuation = when {
            value < 0x800 -> 1
            value < 0x10000 -> 2
            value < 0x200000 -> 3
            value < 0x4000000 -> 4
            value < 0x80000000 -> 5
            else -> 6
        }
        val bytes = ByteArray(continuation + 1)
        var rest = value
        for (i in continuation downTo 1) {
            bytes[i] = (0x80 or (rest and 0x3F).toInt()).toByte()
            rest = rest shr 6
        }
        val lead = (0xFF00 shr (continuation + 1)) and 0xFF // continuation + 1 leading ones
        bytes[0] = (lead or rest.toInt()).toByte()
        return bytes
    }

    private fun crc8(bytes: ByteArray): Int {
        var crc = 0
        for (byte in bytes) {
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF }
        }
        return crc
    }

    private fun crc16(bytes: ByteArray): Int {
        var crc = 0
        for (byte in bytes) {
            crc = crc xor ((byte.toInt() and 0xFF) shl 8)
            repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF }
        }
        return crc
    }

    private fun Buffer.writeU24(value: Int) {
        writeByte((value shr 16).toByte())
        writeShort(value.toShort())
    }

    private const val MIN_BLOCK = 16
    private const val MAX_BLOCK = 65535
}
