package io.github.tiper.vigil.data.platform

/** Random bytes nobody can predict, for passwords. */
internal fun interface SecureBytes {
    fun bytes(count: Int): ByteArray
}

/** The platform's own secure generator. */
internal expect fun secureBytes(count: Int): ByteArray
