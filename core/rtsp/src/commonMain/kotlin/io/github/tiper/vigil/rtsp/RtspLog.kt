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
        // Percent escapes in one case, so each secret needs only one encoded spelling.
        var line = upperEscapes(message())
        // Longest first, so a password that holds the user name goes whole. Before the user name and
        // password before a host, so a secret that looks like one, as `a//b@c`, still matches.
        val spellings = secrets.filterNotNull().filter { it.isNotEmpty() }
            .flatMap { secret -> listOf(upperEscapes(secret), encoded(secret)).map { it to (secret.length >= MIN_SECRET) } }
            .distinct().sortedByDescending { it.first.length }
        for ((spelling, anywhere) in spellings) {
            line = if (anywhere) {
                line.replace(spelling, "<hidden>")
            } else {
                Regex("(?<==)${Regex.escape(spelling)}(?=[_&;/?#\\s]|$)").replace(line) { "<hidden>" }
            }
        }
        sink(line.replace(USER_INFO, "//"))
    }

    /** [text] with its percent escapes in upper case, the line and each secret alike. */
    private fun upperEscapes(text: String) = ENCODED_BYTE.replace(text) { it.value.uppercase() }

    /** [secret] percent-encoded, as an address can hold it. */
    private fun encoded(secret: String): String = secret.encodeToByteArray().joinToString("") { byte ->
        val c = byte.toInt().toChar()
        if (byte >= 0 && (c.isLetterOrDigit() || c in "-._~")) "$c" else "%" + (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
    }

    /** Shorter ones, however they're spelled, are likely parts of the message itself, so they go only as a whole field's value. */
    private const val MIN_SECRET = 3

    private val ENCODED_BYTE = Regex("%[0-9A-Fa-f]{2}")

    /**
     * Up to the last `@` before a `/`, so a password with an `@` in it goes whole. The same as
     * core:domain's `withoutSignIns`, which this module can't see.
     */
    private val USER_INFO = Regex("""//[^/\s]*@""")
}
