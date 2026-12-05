package io.github.tiper.vigil.sync

/** Where secure random bytes come from: each platform's own generator. */
fun interface SecureRandom {
    fun bytes(count: Int): ByteArray
}

/**
 * The devices that sync with each other, all holding the same [key]. Everything they send is
 * sealed with it, so a device without the key can neither read nor change their cameras.
 */
class SyncGroup(val key: ByteArray) {
    init {
        require(key.size == KEY_SIZE)
    }

    /**
     * What the group's devices advertise so they find each other, without giving the key away:
     * the start of an HMAC of a fixed text under the key.
     */
    val tag: String = Sha256.hmac(key, "vigil-sync-group".encodeToByteArray()).copyOf(8).toHex()

    fun seal(plaintext: ByteArray, random: SecureRandom): ByteArray = seal(key, plaintext, random)

    fun open(sealed: ByteArray): ByteArray? = open(key, sealed)

    override fun equals(other: Any?) = other is SyncGroup && key.contentEquals(other.key)

    override fun hashCode() = key.contentHashCode()

    companion object {
        const val KEY_SIZE = 32

        fun create(random: SecureRandom) = SyncGroup(random.bytes(KEY_SIZE))

        /** A random nonce, then the ciphertext and its tag. */
        internal fun seal(key: ByteArray, plaintext: ByteArray, random: SecureRandom): ByteArray {
            val nonce = random.bytes(ChaChaPoly.NONCE)
            return nonce + ChaChaPoly.seal(key, nonce, plaintext)
        }

        internal fun open(key: ByteArray, sealed: ByteArray): ByteArray? {
            if (sealed.size < ChaChaPoly.NONCE + ChaChaPoly.TAG) return null
            return ChaChaPoly.open(key, sealed.copyOf(ChaChaPoly.NONCE), sealed.copyOfRange(ChaChaPoly.NONCE, sealed.size))
        }
    }
}

internal fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
