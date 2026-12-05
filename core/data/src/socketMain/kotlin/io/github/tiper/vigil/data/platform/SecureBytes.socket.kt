package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.sync.secureRandom

internal actual fun secureBytes(count: Int): ByteArray = secureRandom.bytes(count)
