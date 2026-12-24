package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.Sink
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
internal fun writeMovie(out: RawSink, mdatData: RawSource, mdatSize: Long, moov: (dataOffset: Long) -> Box) {
    val ftyp = box("ftyp") { writeString("qt  "); writeInt(0x200); writeString("qt  ") }
    val large = mdatSize >= LARGE_MDAT
    // The samples follow the header, whose size doesn't depend on where they start.
    val headerSize = ftyp.size + moov(0).size + if (large) 16 else 8
    val sink = out.buffered()
    sink.write(ftyp)
    sink.write(moov(headerSize))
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
internal fun minf(header: Box, stbl: Box) = box(
    "minf",
    header,
    handler("dhlr", "alis", "Vigil data handler"),
    box("dinf") { write(fullBox("dref") { writeInt(1); write(fullBox("alis", flags = 1) {}) }) },
    stbl,
)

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

/**
 * One box of the file, [size] bytes with its header. A box starts with its size, so that's known
 * before [writeTo] runs, and a long recording's tables never have to be in memory to be measured.
 */
internal class Box(val size: Long, val writeTo: Sink.() -> Unit)

internal fun Sink.write(box: Box) = box.writeTo(this)

private fun box(type: String, contentSize: Long, content: Sink.() -> Unit) = Box(8 + contentSize) {
    writeInt((8 + contentSize).toInt())
    writeString(type)
    content()
}

/** A short box, made in memory. */
internal fun box(type: String, content: Buffer.() -> Unit): Box {
    val body = Buffer().apply(content).readByteArray()
    return box(type, body.size.toLong()) { write(body) }
}

internal fun box(type: String, vararg parts: Box) = box(type, parts.sumOf { it.size }) { parts.forEach { write(it) } }

internal fun fullBox(type: String, flags: Int = 0, content: Buffer.() -> Unit) = box(type) {
    writeInt(flags) // version 0
    content()
}

/** A box that lists [count] entries of [entrySize] bytes each, which [entries] writes. */
internal fun table(type: String, count: Int, entrySize: Int, entries: Sink.() -> Unit) =
    box(type, 8 + count.toLong() * entrySize) {
        writeInt(0) // version 0, no flags
        writeInt(count)
        entries()
    }

/** How many `Int`s are in this buffer. */
internal val Buffer.intCount: Int get() = (size / Int.SIZE_BYTES).toInt()

/** The size of each sample, from a buffer of `Int`s. */
internal fun stsz(sizes: Buffer) = box("stsz", 12 + sizes.size) {
    writeInt(0) // version 0, no flags
    writeInt(0) // they differ
    writeInt(sizes.intCount)
    write(sizes.copy(), sizes.size)
}

/** How long each sample lasts, from a buffer of `Int`s. */
internal fun stts(durations: Buffer) = runTable("stts", durations, entrySize = 8) { _, count, duration ->
    writeInt(count)
    writeInt(duration)
}

/** A table with one entry for each run of equal neighbours among the `Int`s in [values]. */
internal fun runTable(type: String, values: Buffer, entrySize: Int, entry: Sink.(first: Int, count: Int, value: Int) -> Unit): Box {
    var runs = 0
    values.forEachRun { _, _, _ -> runs++ }
    return table(type, runs, entrySize) { values.forEachRun { first, count, value -> entry(first, count, value) } }
}

/** Goes through runs of equal neighbours among this buffer's `Int`s, leaving them there. The first is number 1, as in the file. */
private inline fun Buffer.forEachRun(action: (first: Int, count: Int, value: Int) -> Unit) {
    val rest = copy()
    var first = 1
    var count = 0
    var value = 0
    while (!rest.exhausted()) {
        val next = rest.readInt()
        if (count > 0 && next != value) {
            action(first, count, value)
            first += count
            count = 0
        }
        value = next
        count++
    }
    if (count > 0) action(first, count, value)
}
