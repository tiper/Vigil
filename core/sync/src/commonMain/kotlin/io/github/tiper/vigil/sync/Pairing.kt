package io.github.tiper.vigil.sync

/**
 * The code a device waiting to pair shows, for someone to type on a device already set up. The
 * key both sides derive from it seals the group's key on its way over, so only a device that
 * was given the code can bring one in, and the code never crosses the network.
 */
class PairingCode private constructor(val text: String) {
    /** The key both devices derive; the waiting device's id salts it, so codes never repeat a key. */
    internal fun key(waitingDeviceId: String): ByteArray =
        Sha256.pbkdf2(text.encodeToByteArray(), "vigil-pairing:$waitingDeviceId".encodeToByteArray(), ITERATIONS)

    override fun equals(other: Any?) = other is PairingCode && text == other.text

    override fun hashCode() = text.hashCode()

    override fun toString() = text

    companion object {
        const val LENGTH = 8

        /** No 0/O, 1/I/L or U, so the code can be read off a TV across the room. */
        const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ"

        /** Enough to slow guessing by someone who recorded a pairing, while staying quick on an old TV. */
        internal const val ITERATIONS = 20_000

        fun create(random: SecureRandom): PairingCode {
            // Rejection sampling keeps every letter equally likely.
            val limit = 256 - 256 % ALPHABET.length
            val text = StringBuilder()
            while (text.length < LENGTH) {
                for (byte in random.bytes(LENGTH)) {
                    val value = byte.toInt() and 0xFF
                    if (value < limit && text.length < LENGTH) text.append(ALPHABET[value % ALPHABET.length])
                }
            }
            return PairingCode(text.toString())
        }

        /** What someone typed, tidied up: case, spaces and dashes don't matter. `null` if it can't be a code. */
        fun parse(typed: String): PairingCode? {
            val text = typed.uppercase().filter { it != ' ' && it != '-' }
            return if (text.length == LENGTH && text.all { it in ALPHABET }) PairingCode(text) else null
        }
    }
}
