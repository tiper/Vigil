package io.github.tiper.vigil.data.media

import java.io.File

/**
 * Bytes free on the disk [directory] is on, asking the nearest folder there is: a missing one,
 * or a link to a disk that's gone, would have no space at all.
 */
internal fun freeSpaceAt(directory: String): Long =
    generateSequence(File(directory).absoluteFile, File::getParentFile).firstOrNull(File::exists)?.usableSpace ?: 0
