package io.github.tiper.vigil.rtsp

/**
 * Where the RTSP client says what it's doing, for a log the user can send when a camera won't
 * play. The app sets [sink]. Sign-ins never reach it: not the Authorization header, not the user
 * name and password before an address's host, and not the client's own ones wherever an address
 * holds them, as a camera that takes them in its path or query has them.
 */
object RtspLog {
    var sink: ((String) -> Unit)? = null

    /** Says [message], with each of [secrets] hidden: put in a path as they are, they can hold any character. */
    internal fun log(vararg secrets: String?, message: () -> String) {
        val sink = sink ?: return
        var line = message().replace(USER_INFO, "//")
        // Longest first, so a password that holds the user name goes whole.
        for (secret in secrets.filterNotNull().filter { it.length >= MIN_SECRET }.sortedByDescending { it.length }) {
            line = line.replace(secret, "<hidden>")
        }
        sink(line)
    }

    /** Shorter ones are likely parts of the message itself. */
    private const val MIN_SECRET = 3

    /**
     * Up to the last `@` before a `/`, so a password with an `@` in it goes whole. The same as
     * core:domain's `withoutSignIns`, which this module can't see.
     */
    private val USER_INFO = Regex("""//[^/\s]*@""")
}
