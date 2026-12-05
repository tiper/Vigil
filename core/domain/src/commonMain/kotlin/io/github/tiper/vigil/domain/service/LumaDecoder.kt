package io.github.tiper.vigil.domain.service

import io.github.tiper.vigil.domain.model.LumaFrame

fun interface LumaDecoder {
    /** @return a coarse greyscale version of [jpeg], or `null` if it can't be read. */
    fun decode(jpeg: ByteArray): LumaFrame?
}
