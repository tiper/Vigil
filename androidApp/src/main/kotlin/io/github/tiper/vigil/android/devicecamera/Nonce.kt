package io.github.tiper.vigil.android.devicecamera

import java.security.SecureRandom

private val random = SecureRandom()

/** A fresh Digest nonce: 16 random bytes in hex. */
internal fun randomNonce(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
