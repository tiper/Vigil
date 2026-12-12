package io.github.tiper.vigil.domain.model

/** What a camera says it is over ONVIF. */
data class CameraModel(val manufacturer: String, val model: String?, val firmware: String? = null) {
    /** Whether it says enough to tell its kind apart from the rest of its maker's. */
    val isKnown: Boolean get() = manufacturer.isNotBlank() && !model.isNullOrBlank()

    /** The same for every camera of its kind, however its firmware writes the names; `null` unless [isKnown]. */
    val key: String? get() = model?.takeIf { isKnown }?.let { "${modelKey(manufacturer)}|${modelKey(it)}" }

    override fun toString(): String = listOfNotNull(manufacturer.ifBlank { null }, model).joinToString(" ")
}

/** [name] as cameras' firmware writes it, in any case and with spaces, dashes or none, made one. */
fun modelKey(name: String): String = name.filter(Char::isLetterOrDigit).lowercase()

/**
 * Where a kind of camera serves its streams, with nothing of one camera in particular: no host and
 * no sign-in. A camera that wants its sign-in in the address has [USER] and [PASSWORD] there instead.
 *
 * @param main the full-screen stream's path and query, as `/Streaming/Channels/101`.
 * @param sub the smaller stream's, for grids, if it has one.
 * @param port the RTSP port, when it isn't the usual one.
 */
data class StreamPaths(val main: String, val sub: String? = null, val port: Int? = null) {
    /** [main] at [host], signed in as [credentials] where it asks for that. */
    fun mainUrl(host: String, port: Int, credentials: Credentials?): String = url(main, host, port, credentials)

    fun subUrl(host: String, port: Int, credentials: Credentials?): String? = sub?.let { url(it, host, port, credentials) }

    private fun url(path: String, host: String, port: Int, credentials: Credentials?): String =
        "rtsp://${urlHost(host)}:$port" + path
            .replace(USER, credentials?.username.orEmpty())
            .replace(PASSWORD, credentials?.password.orEmpty())
            .replace(HOST, host)

    companion object {
        const val USER = "{user}"
        const val PASSWORD = "{password}"
        const val HOST = "{host}"

        /**
         * The paths of a camera's RTSP [url] and [subUrl], with its address and [credentials] taken
         * out; `null` for one that isn't RTSP.
         */
        fun of(url: String, subUrl: String?, credentials: Credentials?): StreamPaths? {
            val main = parse(url, credentials) ?: return null
            val sub = subUrl?.takeIf { it.isNotBlank() }?.let { parse(it, credentials) }?.takeIf { it.second == main.second }
            return StreamPaths(main.first, sub?.first, main.second.takeIf { it != CameraBrand.DEFAULT_RTSP_PORT })
        }

        /** [url]'s path and port, made general; `null` for an address that isn't RTSP. */
        private fun parse(url: String, credentials: Credentials?): Pair<String, Int>? {
            val trimmed = url.trim()
            if (!trimmed.startsWith("rtsp://", ignoreCase = true) && !trimmed.startsWith("rtsps://", ignoreCase = true)) return null
            val (host, port) = hostAndPort(trimmed)
            if (host.isEmpty()) return null
            return general(rtspPath(trimmed) ?: "/", host, credentials) to (port ?: CameraBrand.DEFAULT_RTSP_PORT)
        }

        /** [path] with any sign-in, and the camera's own address, swapped for placeholders. */
        private fun general(path: String, host: String, credentials: Credentials?): String {
            var general = path
            // However the camera asks for them, first, so a field below can't cut one in half. Too
            // short a one can't be told from the rest, and the fields still catch it.
            credentials?.password?.takeIf { it.length >= MIN_SECRET }?.let { general = general.replace(it, PASSWORD) }
            credentials?.username?.takeIf { it.length >= MIN_SECRET }?.let { user ->
                general = SEGMENT.replace(general) { if (it.value == user) USER else it.value }
            }
            general = SIGN_IN_FIELD.replace(general) { match ->
                val (name, separator) = match.destructured
                name + separator + if (name.lowercase() in USER_FIELDS) USER else PASSWORD
            }
            return general.replace(host, HOST)
        }

        private val USER_FIELDS = setOf("user", "usr", "username", "login", "account")

        /** `user=admin`, `pwd=…` and the like, wherever in the path they are. */
        private val SIGN_IN_FIELD = Regex(
            "(?<=[/?&;_.])(user|usr|username|login|account|pass|password|passwd|pwd|psw|token|auth|key)(=)[^&_/;?]*",
            RegexOption.IGNORE_CASE,
        )

        private val SEGMENT = Regex("[^/?&=;_.]+")

        private const val MIN_SECRET = 3
    }
}
