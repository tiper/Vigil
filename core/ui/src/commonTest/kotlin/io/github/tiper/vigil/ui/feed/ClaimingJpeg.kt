package io.github.tiper.vigil.ui.feed

/** This JPEG with its frame header saying it is [width] by [height], whatever its data holds. */
internal fun ByteArray.claiming(width: Int, height: Int): ByteArray = copyOf().also { bytes ->
    val frame = (0 until bytes.size - 1).first { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xC0.toByte() }
    // Marker, length and precision, then the height and the width, two bytes each.
    listOf(height shr 8, height, width shr 8, width).forEachIndexed { i, b -> bytes[frame + 5 + i] = b.toByte() }
}

/** This JPEG with a good header, but data that asks for Huffman tables it doesn't have. */
internal fun ByteArray.damaged(): ByteArray = copyOf().also { bytes ->
    val scan = (0 until bytes.size - 1).first { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xDA.toByte() }
    bytes[scan + 6] = 0x33
}
