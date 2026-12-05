package io.github.tiper.vigil.rtsp

/**
 * Where the RTSP client says what it's doing, for a log the user can send when a camera won't
 * play. The app sets [sink]. Sign-ins never reach it: not the Authorization header, not the
 * user name and password in an address.
 */
object RtspLog {
    var sink: ((String) -> Unit)? = null

    internal fun log(message: () -> String) {
        sink?.invoke(message().replace(USER_INFO, "//"))
    }

    private val USER_INFO = Regex("""//[^/\s@]*@""")
}
