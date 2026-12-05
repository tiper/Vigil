package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.NalType
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** Packs NAL units into RTP the way cameras do, for tests. */
internal class RtpPackets(var sequence: Int = 1000) {
    fun frame(timestamp: Long, nals: List<ByteArray>, maxPayload: Int = 100): List<ByteArray> {
        val payloads = ArrayList<ByteArray>()
        for (nal in nals) {
            if (nal.size <= maxPayload) {
                payloads += nal
                continue
            }
            val chunks = nal.copyOfRange(1, nal.size).toList().chunked(maxPayload)
            chunks.forEachIndexed { i, chunk ->
                var header = nal[0].toInt() and 0x1F
                if (i == 0) header = header or 0x80
                if (i == chunks.lastIndex) header = header or 0x40
                payloads += byteArrayOf(((nal[0].toInt() and 0xE0) or NalType.FU_A).toByte(), header.toByte()) + chunk.toByteArray()
            }
        }
        return payloads.mapIndexed { i, payload -> packet(timestamp, payload, marker = i == payloads.lastIndex) }
    }

    fun stapA(timestamp: Long, nals: List<ByteArray>, marker: Boolean): ByteArray {
        val payload = Buffer().apply {
            writeByte(NalType.STAP_A.toByte())
            nals.forEach {
                writeShort(it.size.toShort())
                write(it)
            }
        }
        return packet(timestamp, payload.readByteArray(), marker)
    }

    fun packet(timestamp: Long, payload: ByteArray, marker: Boolean): ByteArray {
        return Buffer().apply {
            writeByte(0x80.toByte())
            writeByte(((if (marker) 0x80 else 0) or 96).toByte())
            writeShort(sequence++.toShort())
            writeInt(timestamp.toInt())
            writeInt(0x1234)
            write(payload)
        }.readByteArray()
    }

    companion object {
        val SPS = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1F, 1, 2, 3)
        val PPS = byteArrayOf(0x68, 0xCB.toByte(), 0x83.toByte())

        fun idr(size: Int) = ByteArray(size) { if (it == 0) 0x65 else (it % 251).toByte() }

        fun slice(size: Int) = ByteArray(size) { if (it == 0) 0x41 else (it % 13).toByte() }
    }
}
