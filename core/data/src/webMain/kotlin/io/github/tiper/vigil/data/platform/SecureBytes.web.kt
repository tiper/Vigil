package io.github.tiper.vigil.data.platform

import kotlin.random.Random

/** A browser can't be a camera, so nothing asks for these there. */
internal actual fun secureBytes(count: Int): ByteArray = Random.nextBytes(count)
