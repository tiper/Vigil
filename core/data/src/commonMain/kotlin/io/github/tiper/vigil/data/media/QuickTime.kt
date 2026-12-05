package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.io.writeString

/** The parts of a QuickTime file every movie Vigil writes shares. */
internal val IDENTITY = intArrayOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)

/**
 * Rotates clockwise then mirrors: maps a point (x, y) of the picture, y pointing down, to
 * (a·x + c·y + tx, b·x + d·y + ty) on screen.
 */
internal fun orientationMatrix(orientation: PictureOrientation, width: Int, height: Int): IntArray {
    val w = width shl 16
    val h = height shl 16
    val one = 0x10000
    // a, b, c, d, tx, ty
    val m = when (orientation.rotation) {
        Rotation.None -> intArrayOf(one, 0, 0, one, 0, 0)
        Rotation.Quarter -> intArrayOf(0, one, -one, 0, h, 0)
        Rotation.Half -> intArrayOf(-one, 0, 0, -one, w, h)
        Rotation.ThreeQuarters -> intArrayOf(0, -one, one, 0, 0, w)
    }
    if (orientation.mirrored) {
        m[0] = -m[0]
        m[2] = -m[2]
        m[4] = (if (orientation.isSideways) h else w) - m[4]
    }
    return intArrayOf(m[0], m[1], 0, m[2], m[3], 0, m[4], m[5], 0x40000000)
}

internal fun Buffer.writeMatrix(matrix: IntArray) = matrix.forEach(::writeInt)

/** Past 32-bit sizes, the file needs the larger forms of two boxes. */
internal const val LARGE_MDAT = 0xF0000000L

/** Writes a whole movie to [out]: the header [moov] makes, given where the samples start, then the samples from [mdatData]. */
internal fun writeMovie(out: RawSink, mdatData: RawSource, mdatSize: Long, moov: (dataOffset: Long) -> ByteArray) {
    val ftyp = box("ftyp") { writeString("qt  "); writeInt(0x200); writeString("qt  ") }
    val large = mdatSize >= LARGE_MDAT
    // The samples follow the header, whose size doesn't depend on where they start.
    val headerSize = ftyp.size + moov(0).size + if (large) 16 else 8
    val sink = out.buffered()
    sink.write(ftyp)
    sink.write(moov(headerSize.toLong()))
    if (large) {
        sink.writeInt(1)
        sink.writeString("mdat")
        sink.writeLong(16 + mdatSize)
    } else {
        sink.writeInt((8 + mdatSize).toInt())
        sink.writeString("mdat")
    }
    sink.write(mdatData.buffered(), mdatSize)
    sink.close()
}

internal fun mvhd(timescale: Int, duration: Int, nextTrack: Int) = fullBox("mvhd") {
    writeInt(0); writeInt(0); writeInt(timescale); writeInt(duration)
    writeInt(0x10000) // rate
    writeShort(0x100) // volume
    write(ByteArray(10))
    writeMatrix(IDENTITY)
    write(ByteArray(24)) // preview, poster, selection and current times
    writeInt(nextTrack)
}

internal fun tkhd(track: Int, duration: Int, volume: Short, matrix: IntArray, width: Int, height: Int) =
    fullBox("tkhd", flags = 0xF) { // enabled, in movie, preview and poster
        writeInt(0); writeInt(0); writeInt(track); writeInt(0); writeInt(duration) // times, track, duration
        write(ByteArray(8))
        writeShort(0); writeShort(0); writeShort(volume); writeShort(0) // layer, group, volume
        writeMatrix(matrix)
        writeInt(width shl 16)
        writeInt(height shl 16)
    }

internal fun mdhd(timescale: Int, duration: Long) = fullBox("mdhd") {
    writeInt(0); writeInt(0); writeInt(timescale); writeInt(duration.toInt()); writeShort(0); writeShort(0)
}

internal fun vmhd() = fullBox("vmhd", flags = 1) { write(ByteArray(8)) }

/** The rest of a track: [header] says what kind it is, [stbl] where its samples are. */
internal fun minf(header: ByteArray, stbl: ByteArray) = box("minf") {
    write(header)
    write(handler("dhlr", "alis", "Vigil data handler"))
    write(box("dinf") { write(fullBox("dref") { writeInt(1); write(fullBox("alis", flags = 1) {}) }) })
    write(stbl)
}

internal fun handler(type: String, subtype: String, name: String) = fullBox("hdlr") {
    writeString(type)
    writeString(subtype)
    write(ByteArray(12)) // manufacturer, flags, mask
    write(pascalString(name, name.length + 1))
}

internal fun pascalString(text: String, size: Int) = ByteArray(size).also {
    it[0] = text.length.toByte()
    text.encodeToByteArray().copyInto(it, 1)
}

internal fun box(type: String, content: Buffer.() -> Unit): ByteArray {
    val body = Buffer().apply(content)
    return Buffer().apply {
        writeInt(8 + body.size.toInt())
        writeString(type)
        transferFrom(body)
    }.readByteArray()
}

internal fun fullBox(type: String, flags: Int = 0, content: Buffer.() -> Unit) = box(type) {
    writeInt(flags) // version 0
    content()
}

/** Equal neighbours grouped as (count, value), as `stts` stores durations. */
internal fun List<Int>.runs(): List<Pair<Int, Int>> = buildList {
    for (value in this@runs) {
        val last = lastOrNull()
        if (last != null && last.second == value) set(lastIndex, last.first + 1 to value) else add(1 to value)
    }
}
