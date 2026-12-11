package io.github.tiper.vigil.rtsp

/** SHA-256 (FIPS 180-4), needed only for Digest authentication with cameras that ask for it instead of MD5. */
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

    fun hex(text: String): String = digest(text.encodeToByteArray()).joinToString("") {
        (it.toInt() and 0xFF).toString(16).padStart(2, '0')
    }

    fun digest(input: ByteArray): ByteArray {
        val bitLength = input.size.toLong() * 8
        val paddedSize = ((input.size + 8) / 64 + 1) * 64
        val message = input.copyOf(paddedSize)
        message[input.size] = 0x80.toByte()
        for (i in 0 until 8) message[paddedSize - 1 - i] = (bitLength ushr (8 * i)).toByte()

        val h = intArrayOf(0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6, 0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19)
        val w = IntArray(64)
        for (chunk in 0 until paddedSize step 64) {
            for (i in 0 until 16) {
                val o = chunk + i * 4
                w[i] = (message[o].toInt() and 0xFF shl 24) or (message[o + 1].toInt() and 0xFF shl 16) or
                    (message[o + 2].toInt() and 0xFF shl 8) or (message[o + 3].toInt() and 0xFF)
            }
            for (i in 16 until 64) {
                val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            val v = h.copyOf()
            for (i in 0 until 64) {
                val s1 = v[4].rotateRight(6) xor v[4].rotateRight(11) xor v[4].rotateRight(25)
                val choice = (v[4] and v[5]) xor (v[4].inv() and v[6])
                val t1 = v[7] + s1 + choice + K[i] + w[i]
                val s0 = v[0].rotateRight(2) xor v[0].rotateRight(13) xor v[0].rotateRight(22)
                val majority = (v[0] and v[1]) xor (v[0] and v[2]) xor (v[1] and v[2])
                v.copyInto(v, 1, 0, 7)
                v[4] += t1
                v[0] = t1 + s0 + majority
            }
            for (i in h.indices) h[i] += v[i]
        }
        return ByteArray(32) { (h[it / 4] ushr (24 - 8 * (it % 4))).toByte() }
    }
}
