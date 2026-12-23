package io.github.tiper.vigil.rtsp

import kotlin.io.encoding.Base64
import kotlin.random.Random

/** Signs requests for a `WWW-Authenticate` challenge, preferring Digest over Basic. */
internal fun interface Authenticator {
    fun authorization(method: String, uri: String): String

    companion object {
        /**
         * `null` if none of [challenges], `WWW-Authenticate` values, is a scheme Vigil supports, or
         * only Basic is and [basic] is false.
         */
        fun forChallenges(
            challenges: List<String>,
            username: String,
            password: String,
            basic: Boolean = true,
            cnonce: () -> String = { Random.nextLong().toULong().toString(16) },
        ): Authenticator? {
            val offered = challenges.flatMap(::split)
            // Cameras that take more than one algorithm ask once for each, the one they'd rather have first.
            offered.filter { it.startsWith("Digest", ignoreCase = true) }
                .firstNotNullOfOrNull { digest(it, username, password, cnonce) }?.let { return it }
            if (basic && offered.any { it.startsWith("Basic", ignoreCase = true) }) {
                val token = Base64.encode("$username:$password".encodeToByteArray())
                return Authenticator { _, _ -> "Basic $token" }
            }
            return null
        }

        /** Whether one of [challenges] says the password was right and only the nonce has expired. */
        fun isStale(challenges: List<String>): Boolean =
            challenges.any { parameters(it.substringAfter(' '))["stale"].equals("true", ignoreCase = true) }

        /** `null` for a challenge Vigil can't sign as asked: anything else is refused like a wrong password. */
        private fun digest(challenge: String, username: String, password: String, newCnonce: () -> String): Authenticator? {
            val fields = parameters(challenge.substringAfter(' '))
            if (!signable(fields)) return null
            val algorithm = fields["algorithm"].orEmpty().ifEmpty { MD5 }
            val perSession = algorithm.uppercase().endsWith(SESSION)
            val hash = hashFor(algorithm) ?: return null
            val realm = fields["realm"].orEmpty()
            val nonce = fields["nonce"].orEmpty()
            val opaque = fields["opaque"]
            val qop = protections(fields)?.let { AUTH }
            // The count tells requests apart, so one will do for them all, as "-sess" needs.
            val cnonce = newCnonce()
            val ha1 = hash("$username:$realm:$password").let { if (perSession) hash("$it:$nonce:$cnonce") else it }
            val quotedUsername = username.replace("\\", "\\\\").replace("\"", "\\\"")
            var count = 0
            return Authenticator { method, uri ->
                val ha2 = hash("$method:$uri")
                buildString {
                    append("Digest username=\"$quotedUsername\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\"")
                    // MD5 goes without saying, as older cameras expect.
                    if (!algorithm.equals(MD5, ignoreCase = true)) append(", algorithm=$algorithm")
                    if (qop != null) {
                        val nc = (++count).toString(16).padStart(8, '0')
                        append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
                        append(", response=\"${hash("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")}\"")
                    } else {
                        if (perSession) append(", cnonce=\"$cnonce\"")
                        append(", response=\"${hash("$ha1:$nonce:$ha2")}\"")
                    }
                    if (opaque != null) append(", opaque=\"$opaque\"")
                }
            }
        }

        /** Whether Vigil can answer [challenge], a Digest `WWW-Authenticate` value, with the algorithm and protection it asks for. */
        fun isSupportedDigest(challenge: String): Boolean =
            challenge.trimStart().startsWith("Digest", ignoreCase = true) &&
                signable(parameters(challenge.trimStart().substringAfter(' ')))

        /**
         * Whether Vigil has the algorithm a Digest challenge's [fields] ask for, and the protection:
         * `auth` alone, as signing the body too (`auth-int`) isn't done, and a camera that asks for a
         * protection turns down an answer without one.
         */
        private fun signable(fields: Map<String, String>): Boolean =
            hashFor(fields["algorithm"].orEmpty().ifEmpty { MD5 }) != null &&
                protections(fields)?.contains(AUTH) != false

        /** The protections a Digest challenge offers; `null` when it names none, as some write with `qop=""`. */
        private fun protections(fields: Map<String, String>): List<String>? =
            fields["qop"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null }

        /** The hash of a Digest algorithm, "-sess" or not; `null` for one Vigil doesn't have. */
        @OptIn(ExperimentalStdlibApi::class)
        private fun hashFor(algorithm: String): ((String) -> String)? = when (algorithm.uppercase().removeSuffix(SESSION)) {
            MD5 -> Md5::hex
            "SHA-256" -> { text -> Sha256.digest(text.encodeToByteArray()).toHexString() }
            else -> null
        }

        private const val MD5 = "MD5"
        private const val AUTH = "auth"
        private const val SESSION = "-SESS"

        /** The challenges of one header, which can hold several: `Digest realm="a", nonce="b", Basic realm="a"`. */
        private fun split(header: String): List<String> {
            // Blanked out, so that nothing quoted is taken for a scheme.
            val unquoted = QUOTED.replace(header) { "_".repeat(it.value.length) }
            val starts = SCHEME.findAll(unquoted).map { it.range.first + it.value.indexOf(it.groupValues[1]) }.toList()
            if (starts.isEmpty()) return listOf(header.trim())
            return starts.mapIndexed { index, start -> header.substring(start, starts.getOrElse(index + 1) { header.length }).trim().trimEnd(',') }
        }

        private val QUOTED = Regex("\"[^\"]*\"")

        /** A scheme's name: a word with another and an `=` after it, where its parameters start. */
        private val SCHEME = Regex("""(?:^|,)\s*([A-Za-z][A-Za-z0-9-]*)\s+(?=[A-Za-z0-9_-]+\s*=)""")

        // A key starts a word: tried from inside one too, a long word with no `=` takes quadratic time.
        private val PARAMETER = Regex("""(?<![A-Za-z0-9_-])([A-Za-z0-9_-]+)\s*=\s*(?:"([^"]*)"|([^,\s]*))""")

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
 * on [uri], or `null` for a challenge that isn't Digest or asks for an algorithm Vigil doesn't
 * have. For HTTP clients: the same signing as RTSP's, which takes SHA-256 as well as MD5.
 */
fun digestAuthorization(challenge: String, username: String, password: String, method: String, uri: String): String? {
    if (!challenge.trimStart().startsWith("Digest", ignoreCase = true)) return null
    return Authenticator.forChallenges(listOf(challenge.trimStart()), username, password)?.authorization(method, uri)
}

/**
 * The `Authorization` that answers [challenges] (`WWW-Authenticate` values, each perhaps holding
 * several) for [method] on [uri]: Digest when one is offered, and Basic only where [basic] allows,
 * as it hands the password to whoever asked. `null` when none of them can be answered.
 */
fun httpAuthorization(challenges: List<String>, username: String, password: String, method: String, uri: String, basic: Boolean): String? =
    Authenticator.forChallenges(challenges, username, password, basic)?.authorization(method, uri)

/** Whether [digestAuthorization] can answer [challenge]. */
fun isSupportedDigest(challenge: String): Boolean = Authenticator.isSupportedDigest(challenge)
