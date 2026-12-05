package io.github.tiper.vigil.sync

/**
 * The few primitives sync needs, in plain Kotlin so every platform (Node on webOS included)
 * runs the same code: SHA-256 (FIPS 180-4), HMAC (RFC 2104), PBKDF2 (RFC 8018) and
 * ChaCha20-Poly1305 (RFC 8439).
 */
internal object Sha256 {
    private val K = intArrayOf(
        0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
        -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
        -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
        -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0xbf1ca7b, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e,
    )

    fun hash(message: ByteArray): ByteArray {
        val h = intArrayOf(0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6, 0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19)
        val bitLength = message.size.toLong() * 8
        val padded = ByteArray(((message.size + 9 + 63) / 64) * 64)
        message.copyInto(padded)
        padded[message.size] = 0x80.toByte()
        for (i in 0 until 8) padded[padded.size - 1 - i] = (bitLength ushr (8 * i)).toByte()
        val w = IntArray(64)
        for (block in padded.indices step 64) {
            for (t in 0 until 16) w[t] = padded.int(block + t * 4)
            for (t in 16 until 64) {
                val s0 = w[t - 15].rotateRight(7) xor w[t - 15].rotateRight(18) xor (w[t - 15] ushr 3)
                val s1 = w[t - 2].rotateRight(17) xor w[t - 2].rotateRight(19) xor (w[t - 2] ushr 10)
                w[t] = w[t - 16] + s0 + w[t - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
            var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (t in 0 until 64) {
                val t1 = hh + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + K[t] + w[t]
                val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
                hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
        }
        return ByteArray(32).also { out -> h.forEachIndexed { i, v -> out.putInt(i * 4, v) } }
    }

    fun hmac(key: ByteArray, message: ByteArray): ByteArray {
        val block = (if (key.size > 64) hash(key) else key).copyOf(64)
        val inner = ByteArray(64) { (block[it].toInt() xor 0x36).toByte() }
        val outer = ByteArray(64) { (block[it].toInt() xor 0x5c).toByte() }
        return hash(outer + hash(inner + message))
    }

    /** PBKDF2-HMAC-SHA256, for one 32-byte key. */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        var u = hmac(password, salt + byteArrayOf(0, 0, 0, 1))
        val result = u.copyOf()
        repeat(iterations - 1) {
            u = hmac(password, u)
            for (i in result.indices) result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
        }
        return result
    }
}

/** ChaCha20-Poly1305 authenticated encryption (RFC 8439), with a 32-byte key and 12-byte nonce. */
internal object ChaChaPoly {
    const val NONCE = 12
    const val TAG = 16

    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        val ciphertext = chacha20(key, nonce, 1, plaintext)
        return ciphertext + tag(key, nonce, aad, ciphertext)
    }

    /** The plaintext, or `null` if [sealed] was tampered with or made with another key. */
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray? {
        if (sealed.size < TAG) return null
        val ciphertext = sealed.copyOfRange(0, sealed.size - TAG)
        val expected = tag(key, nonce, aad, ciphertext)
        var difference = 0
        for (i in 0 until TAG) difference = difference or (expected[i].toInt() xor sealed[sealed.size - TAG + i].toInt())
        return if (difference == 0) chacha20(key, nonce, 1, ciphertext) else null
    }

    private fun tag(key: ByteArray, nonce: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val oneTimeKey = block(key, nonce, 0).copyOf(32)
        val data = pad16(aad) + pad16(ciphertext) + le64(aad.size.toLong()) + le64(ciphertext.size.toLong())
        return poly1305(oneTimeKey, data)
    }

    internal fun chacha20(key: ByteArray, nonce: ByteArray, counter: Int, input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var offset = 0
        var blockCounter = counter
        while (offset < input.size) {
            val stream = block(key, nonce, blockCounter++)
            for (i in 0 until minOf(64, input.size - offset)) out[offset + i] = (input[offset + i].toInt() xor stream[i].toInt()).toByte()
            offset += 64
        }
        return out
    }

    private fun block(key: ByteArray, nonce: ByteArray, counter: Int): ByteArray {
        val state = IntArray(16)
        state[0] = 0x61707865; state[1] = 0x3320646e; state[2] = 0x79622d32; state[3] = 0x6b206574
        for (i in 0 until 8) state[4 + i] = key.intLe(i * 4)
        state[12] = counter
        for (i in 0 until 3) state[13 + i] = nonce.intLe(i * 4)
        val x = state.copyOf()
        repeat(10) {
            quarter(x, 0, 4, 8, 12); quarter(x, 1, 5, 9, 13); quarter(x, 2, 6, 10, 14); quarter(x, 3, 7, 11, 15)
            quarter(x, 0, 5, 10, 15); quarter(x, 1, 6, 11, 12); quarter(x, 2, 7, 8, 13); quarter(x, 3, 4, 9, 14)
        }
        return ByteArray(64).also { out -> for (i in 0 until 16) out.putIntLe(i * 4, x[i] + state[i]) }
    }

    private fun quarter(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(16)
        x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(12)
        x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(8)
        x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(7)
    }

    /** Poly1305 with 26-bit limbs, as in the reference "donna" implementation. */
    private fun poly1305(key: ByteArray, message: ByteArray): ByteArray {
        val r0 = key.intLe(0) and 0x3ffffff
        val r1 = (key.intLe(3) ushr 2) and 0x3ffff03
        val r2 = (key.intLe(6) ushr 4) and 0x3ffc0ff
        val r3 = (key.intLe(9) ushr 6) and 0x3f03fff
        val r4 = (key.intLe(12) ushr 8) and 0x00fffff
        val s1 = r1 * 5L; val s2 = r2 * 5L; val s3 = r3 * 5L; val s4 = r4 * 5L
        var h0 = 0L; var h1 = 0L; var h2 = 0L; var h3 = 0L; var h4 = 0L
        var offset = 0
        while (offset < message.size) {
            val chunk = ByteArray(17)
            val length = minOf(16, message.size - offset)
            message.copyInto(chunk, 0, offset, offset + length)
            chunk[length] = 1
            h0 += chunk.intLe(0).toLong() and 0x3ffffff
            h1 += (chunk.intLe(3).toLong() ushr 2) and 0x3ffffff
            h2 += (chunk.intLe(6).toLong() ushr 4) and 0x3ffffff
            h3 += (chunk.intLe(9).toLong() ushr 6) and 0x3ffffff
            h4 += ((chunk.intLe(12).toLong() and 0xffffffffL) ushr 8) or ((chunk[16].toLong() and 0xff) shl 24)
            val d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1
            var d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2
            var d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3
            var d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4
            var d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0
            var c = d0 ushr 26; h0 = d0 and 0x3ffffff
            d1 += c; c = d1 ushr 26; h1 = d1 and 0x3ffffff
            d2 += c; c = d2 ushr 26; h2 = d2 and 0x3ffffff
            d3 += c; c = d3 ushr 26; h3 = d3 and 0x3ffffff
            d4 += c; c = d4 ushr 26; h4 = d4 and 0x3ffffff
            h0 += c * 5; c = h0 ushr 26; h0 = h0 and 0x3ffffff
            h1 += c
            offset += 16
        }
        var c = h1 ushr 26; h1 = h1 and 0x3ffffff
        h2 += c; c = h2 ushr 26; h2 = h2 and 0x3ffffff
        h3 += c; c = h3 ushr 26; h3 = h3 and 0x3ffffff
        h4 += c; c = h4 ushr 26; h4 = h4 and 0x3ffffff
        h0 += c * 5; c = h0 ushr 26; h0 = h0 and 0x3ffffff
        h1 += c
        // h - p, taken if it doesn't go negative.
        var g0 = h0 + 5; c = g0 ushr 26; g0 = g0 and 0x3ffffff
        var g1 = h1 + c; c = g1 ushr 26; g1 = g1 and 0x3ffffff
        var g2 = h2 + c; c = g2 ushr 26; g2 = g2 and 0x3ffffff
        var g3 = h3 + c; c = g3 ushr 26; g3 = g3 and 0x3ffffff
        val g4 = h4 + c - (1L shl 26)
        if (g4 >= 0) { h0 = g0; h1 = g1; h2 = g2; h3 = g3; h4 = g4 }
        val f0 = (h0 or (h1 shl 26)) and 0xffffffffL
        val f1 = ((h1 ushr 6) or (h2 shl 20)) and 0xffffffffL
        val f2 = ((h2 ushr 12) or (h3 shl 14)) and 0xffffffffL
        val f3 = ((h3 ushr 18) or (h4 shl 8)) and 0xffffffffL
        var acc = f0 + (key.intLe(16).toLong() and 0xffffffffL)
        val out = ByteArray(16)
        out.putIntLe(0, acc.toInt())
        acc = f1 + (key.intLe(20).toLong() and 0xffffffffL) + (acc ushr 32)
        out.putIntLe(4, acc.toInt())
        acc = f2 + (key.intLe(24).toLong() and 0xffffffffL) + (acc ushr 32)
        out.putIntLe(8, acc.toInt())
        acc = f3 + (key.intLe(28).toLong() and 0xffffffffL) + (acc ushr 32)
        out.putIntLe(12, acc.toInt())
        return out
    }

    private fun pad16(bytes: ByteArray) = if (bytes.size % 16 == 0) bytes else bytes + ByteArray(16 - bytes.size % 16)

    private fun le64(value: Long) = ByteArray(8) { (value ushr (8 * it)).toByte() }
}

private fun ByteArray.int(at: Int) =
    (this[at].toInt() and 0xFF shl 24) or (this[at + 1].toInt() and 0xFF shl 16) or (this[at + 2].toInt() and 0xFF shl 8) or (this[at + 3].toInt() and 0xFF)

private fun ByteArray.putInt(at: Int, value: Int) {
    for (i in 0 until 4) this[at + i] = (value ushr (24 - 8 * i)).toByte()
}

private fun ByteArray.intLe(at: Int) =
    (this[at].toInt() and 0xFF) or (this[at + 1].toInt() and 0xFF shl 8) or (this[at + 2].toInt() and 0xFF shl 16) or (this[at + 3].toInt() and 0xFF shl 24)

private fun ByteArray.putIntLe(at: Int, value: Int) {
    for (i in 0 until 4) this[at + i] = (value ushr (8 * i)).toByte()
}

/**
 * A slow, salted hash of a short secret such as a PIN (PBKDF2-HMAC-SHA256), so a copy of the
 * stored value doesn't give it away at a glance.
 */
fun passcodeHash(passcode: String, salt: ByteArray, iterations: Int): ByteArray =
    Sha256.pbkdf2(passcode.encodeToByteArray(), salt, iterations)
