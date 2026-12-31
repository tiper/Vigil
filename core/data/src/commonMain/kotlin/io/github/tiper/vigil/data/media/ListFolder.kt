package io.github.tiper.vigil.data.media

import kotlinx.io.files.Path

/**
 * What's in [folder], or an [kotlinx.io.IOException] if it can't be read. On the JVM, kotlinx-io
 * lists a folder it isn't allowed to read as an empty one, which would pass for having nothing in it.
 */
internal expect fun listFolder(folder: Path): Collection<Path>
