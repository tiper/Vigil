package io.github.tiper.vigil.rtsp

/**
 * Where the RTSP client says what it's doing, for a log the user can send when a camera won't
 * play. The app sets [sink]. The Authorization header never reaches it, nor the user name and
 * password before an address's host; a sign-in a camera takes in its path or query is the sink's
 * to take out, as the app's notes do for every line.
 */
object RtspLog {
    var sink: ((String) -> Unit)? = null

    internal fun log(message: () -> String) {
        sink?.invoke(message().replace(USER_INFO, "//"))
    }

    /** Up to the last `@` before the path, so a password with an `@` in it goes whole. */
    private val USER_INFO = Regex("""//[^/\s]*@""")
}
