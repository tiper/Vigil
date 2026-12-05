package io.github.tiper.vigil.rtsp

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** SHA-1, needed only for the WS-Security password digest that ONVIF mandates, asking and answering. */
internal object Sha1 {
    fun digest(input: ByteArray): ByteArray {
        val bitLength = input.size.toLong() * 8
        val paddedSize = ((input.size + 8) / 64 + 1) * 64
        val message = input.copyOf(paddedSize)
        message[input.size] = 0x80.toByte()
        for (i in 0 until 8) message[paddedSize - 1 - i] = (bitLength ushr (8 * i)).toByte()

        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()
        val w = IntArray(80)
        for (chunk in 0 until paddedSize step 64) {
            for (i in 0 until 16) {
                val o = chunk + i * 4
                w[i] = (message[o].toInt() and 0xFF shl 24) or (message[o + 1].toInt() and 0xFF shl 16) or
                    (message[o + 2].toInt() and 0xFF shl 8) or (message[o + 3].toInt() and 0xFF)
            }
            for (i in 16 until 80) w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)

            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            for (i in 0 until 80) {
                val (f, k) = when (i) {
                    in 0..19 -> ((b and c) or (b.inv() and d)) to 0x5A827999
                    in 20..39 -> (b xor c xor d) to 0x6ED9EBA1
                    in 40..59 -> ((b and c) or (b and d) or (c and d)) to 0x8F1BBCDC.toInt()
                    else -> (b xor c xor d) to 0xCA62C1D6.toInt()
                }
                val temp = a.rotateLeft(5) + f + e + k + w[i]
                e = d
                d = c
                c = b.rotateLeft(30)
                b = a
                a = temp
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
        }
        return intArrayOf(h0, h1, h2, h3, h4).flatMap { h -> (3 downTo 0).map { (h ushr (8 * it)).toByte() } }.toByteArray()
    }
}

/**
 * ONVIF's WS-Security password digest: SHA-1 over the nonce, the time the client wrote and the
 * password, in Base64. Both sides of ONVIF need it — the client to sign in to a camera, a camera
 * to check a client — so the formula lives here rather than in each.
 */
@OptIn(ExperimentalEncodingApi::class)
fun wsSecurityDigest(nonce: ByteArray, created: String, password: String): String =
    Base64.encode(Sha1.digest(nonce + created.encodeToByteArray() + password.encodeToByteArray()))
