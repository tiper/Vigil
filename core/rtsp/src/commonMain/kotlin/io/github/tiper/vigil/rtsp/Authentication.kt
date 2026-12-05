package io.github.tiper.vigil.rtsp

import kotlin.io.encoding.Base64
import kotlin.random.Random

/** Signs requests for a `WWW-Authenticate` challenge, preferring Digest over Basic. */
internal fun interface Authenticator {
    fun authorization(method: String, uri: String): String

    companion object {
        /** `null` if none of [challenges] is a scheme Vigil supports. */
        fun forChallenges(
            challenges: List<String>,
            username: String,
            password: String,
            cnonce: () -> String = { Random.nextLong().toULong().toString(16) },
        ): Authenticator? {
            challenges.firstOrNull { it.startsWith("Digest", ignoreCase = true) }?.let { return digest(it, username, password, cnonce) }
            if (challenges.any { it.startsWith("Basic", ignoreCase = true) }) {
                val token = Base64.encode("$username:$password".encodeToByteArray())
                return Authenticator { _, _ -> "Basic $token" }
            }
            return null
        }

        private fun digest(challenge: String, username: String, password: String, newCnonce: () -> String): Authenticator {
            val fields = parameters(challenge.substringAfter(' '))
            val realm = fields["realm"].orEmpty()
            val nonce = fields["nonce"].orEmpty()
            val opaque = fields["opaque"]
            val qop = fields["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
            val ha1 = Md5.hex("$username:$realm:$password")
            var count = 0
            return Authenticator { method, uri ->
                val ha2 = Md5.hex("$method:$uri")
                buildString {
                    append("Digest username=\"$username\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\"")
                    if (qop != null) {
                        val nc = (++count).toString(16).padStart(8, '0')
                        val cnonce = newCnonce()
                        append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
                        append(", response=\"${Md5.hex("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")}\"")
                    } else {
                        append(", response=\"${Md5.hex("$ha1:$nonce:$ha2")}\"")
                    }
                    if (opaque != null) append(", opaque=\"$opaque\"")
                }
            }
        }

        private val PARAMETER = Regex("""([A-Za-z0-9_-]+)\s*=\s*(?:"([^"]*)"|([^,\s]*))""")

        /** `key="value", key=value, …`, where quoted values may contain commas. */
        internal fun parameters(text: String): Map<String, String> {
            val result = mutableMapOf<String, String>()
            for (match in PARAMETER.findAll(text)) {
                result[match.groupValues[1].lowercase()] = match.groups[2]?.value ?: match.groupValues[3]
            }
            return result
        }
    }
}

/**
 * The `Authorization` that answers a Digest [challenge] (a `WWW-Authenticate` value) for [method]
 * on [uri], or `null` for a challenge that isn't Digest. For HTTP clients on platforms with no
 * MD5 of their own: this one is Vigil's, the same that signs RTSP.
 */
fun digestAuthorization(challenge: String, username: String, password: String, method: String, uri: String): String? {
    if (!challenge.trimStart().startsWith("Digest", ignoreCase = true)) return null
    return Authenticator.forChallenges(listOf(challenge.trimStart()), username, password)?.authorization(method, uri)
}
