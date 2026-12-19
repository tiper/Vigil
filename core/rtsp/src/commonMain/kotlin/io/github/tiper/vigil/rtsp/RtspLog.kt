package io.github.tiper.vigil.rtsp

/**
 * Where the RTSP client says what it's doing, for a log the user can send when a camera won't
 * play. The app sets [sink]. Sign-ins never reach it: not the Authorization header, not the user
 * name and password before an address's host, and not the client's own ones wherever an address
 * holds them, as they are or percent-encoded, as a camera that takes them in its path or query has them.
 */
object RtspLog {
    var sink: ((String) -> Unit)? = null

    /** Says [message], with each of [secrets] hidden: put in a path as they are, they can hold any character. */
    internal fun log(vararg secrets: String?, message: () -> String) {
        val sink = sink ?: return
        var line = message().replace(USER_INFO, "//")
        // Longest first, so a password that holds the user name goes whole.
        for (secret in secrets.filterNotNull().flatMap(::spellings).distinct().sortedByDescending { it.length }) {
            line = if (secret.length >= MIN_SECRET) {
                line.replace(secret, "<hidden>")
            } else {
                Regex("(?<==)${Regex.escape(secret)}(?=[_&;/?#\\s]|$)").replace(line) { "<hidden>" }
            }
        }
        sink(line)
    }

    /** [secret] as it is, and percent-encoded in upper and lower case, as an address can hold it. */
    private fun spellings(secret: String): List<String> {
        if (secret.isEmpty()) return emptyList()
        val encoded = secret.encodeToByteArray().joinToString("") { byte ->
            val c = byte.toInt().toChar()
            if (byte >= 0 && (c.isLetterOrDigit() || c in "-._~")) "$c" else "%" + (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
        }
        return listOf(secret, encoded, ENCODED_BYTE.replace(encoded) { it.value.lowercase() })
    }

    /** Shorter ones are likely parts of the message itself, so they go only as a whole field's value. */
    private const val MIN_SECRET = 3

    private val ENCODED_BYTE = Regex("%[0-9A-F]{2}")

    /**
     * Up to the last `@` before a `/`, so a password with an `@` in it goes whole. The same as
     * core:domain's `withoutSignIns`, which this module can't see.
     */
    private val USER_INFO = Regex("""//[^/\s]*@""")
}
