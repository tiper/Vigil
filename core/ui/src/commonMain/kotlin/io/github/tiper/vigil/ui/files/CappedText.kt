package io.github.tiper.vigil.ui.files

/** Far more than any camera list needs, and little enough to hold in memory without a second thought. */
internal const val MAX_TEXT_FILE_BYTES = 4 * 1024 * 1024

/**
 * The UTF-8 text [read] gives, or `null` once it passes [MAX_TEXT_FILE_BYTES], so a huge file is
 * never held whole. [read] fills `buffer` from `offset` like `InputStream.read`, giving -1 at the end.
 */
internal fun readCappedText(read: (buffer: ByteArray, offset: Int, length: Int) -> Int): String? {
    var bytes = ByteArray(8 * 1024)
    var size = 0
    while (true) {
        if (size == bytes.size) {
            if (size > MAX_TEXT_FILE_BYTES) return null
            bytes = bytes.copyOf(minOf(size * 2, MAX_TEXT_FILE_BYTES + 1))
        }
        val count = read(bytes, size, bytes.size - size)
        if (count < 0) break
        size += count
    }
    return if (size > MAX_TEXT_FILE_BYTES) null else bytes.decodeToString(0, size)
}
