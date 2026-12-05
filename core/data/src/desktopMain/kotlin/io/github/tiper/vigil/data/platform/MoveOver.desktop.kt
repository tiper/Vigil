package io.github.tiper.vigil.data.platform

import kotlinx.io.files.Path

internal actual fun renameOver(from: Path, target: Path, unsupported: UnsupportedOperationException): Unit = throw unsupported
