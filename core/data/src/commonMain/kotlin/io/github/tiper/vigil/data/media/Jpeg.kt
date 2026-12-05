package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.io.writeString

internal object Jpeg {
    /** Width and height from the frame header (SOF0–SOF15, except DHT/JPG/DAC), or `null`. */
    fun dimensions(jpeg: ByteArray): Pair<Int, Int>? {
        var i = 2
        while (i + 9 < jpeg.size) {
            if (jpeg[i] != 0xFF.toByte()) return null
            val marker = jpeg[i + 1].toInt() and 0xFF
            val length = jpeg.u16(i + 2)
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                return jpeg.u16(i + 7) to jpeg.u16(i + 5)
            }
            i += 2 + length
        }
        return null
    }

    /**
     * [jpeg] with an Exif orientation tag, so viewers show it turned the way [orientation] says
     * without re-encoding. Any Exif block the camera added is replaced.
     */
    fun withOrientation(jpeg: ByteArray, orientation: PictureOrientation): ByteArray {
        if (orientation == PictureOrientation() || jpeg.size < 4) return jpeg
        val tag = when (orientation.rotation) {
            Rotation.None -> if (orientation.mirrored) 2 else 1
            Rotation.Quarter -> if (orientation.mirrored) 5 else 6
            Rotation.Half -> if (orientation.mirrored) 4 else 3
            Rotation.ThreeQuarters -> if (orientation.mirrored) 7 else 8
        }
        val exif = Buffer().apply {
            writeShort(0xFFE1.toShort())
            writeShort(34) // APP1 length, itself included
            writeString("Exif")
            writeShort(0)
            writeString("MM") // big-endian TIFF
            writeShort(42)
            writeInt(8) // first IFD
            writeShort(1) // one entry
            writeShort(0x0112) // Orientation
            writeShort(3) // SHORT
            writeInt(1)
            writeShort(tag.toShort())
            writeShort(0)
            writeInt(0) // no next IFD
        }
        val out = Buffer()
        out.write(jpeg, 0, 2) // SOI
        out.transferFrom(exif)
        // Copy the other segments up to the image data, leaving out existing Exif.
        var i = 2
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val marker = jpeg[i + 1].toInt() and 0xFF
            if (marker == 0xDA) break // start of scan: the rest is image data
            val end = i + 2 + jpeg.u16(i + 2)
            val isExif = marker == 0xE1 && jpeg.decodeToString(i + 4, minOf(i + 8, jpeg.size)) == "Exif"
            if (!isExif) out.write(jpeg, i, minOf(end, jpeg.size))
            i = end
        }
        if (i < jpeg.size) out.write(jpeg, i, jpeg.size)
        return out.readByteArray()
    }

    private fun ByteArray.u16(index: Int) = ((this[index].toInt() and 0xFF) shl 8) or (this[index + 1].toInt() and 0xFF)
}
