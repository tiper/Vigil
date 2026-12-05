package io.github.tiper.vigil.rtsp

/** An `rtsp://[user[:password]@]host[:port]/path` address, or `rtsps://` for one over TLS. */
internal class RtspUrl private constructor(
    val host: String,
    val port: Int,
    val secure: Boolean,
    private val authority: String,
    private val path: String,
    val username: String?,
    val password: String?,
) {
    /** The address as requests carry it: credentials go in the Authorization header instead. */
    override fun toString(): String = "${if (secure) SECURE_SCHEME else SCHEME}$authority$path"

    companion object {
        const val DEFAULT_PORT = 554
        const val SECURE_DEFAULT_PORT = 322
        private const val SCHEME = "rtsp://"
        private const val SECURE_SCHEME = "rtsps://"

        /** @throws IllegalArgumentException if [url] isn't an RTSP address. */
        fun parse(url: String): RtspUrl {
            val secure = url.startsWith(SECURE_SCHEME, ignoreCase = true)
            require(secure || url.startsWith(SCHEME, ignoreCase = true)) { "Not an RTSP address" }
            val rest = url.substring((if (secure) SECURE_SCHEME else SCHEME).length)
            val authorityEnd = rest.indexOfAny(charArrayOf('/', '?')).let { if (it < 0) rest.length else it }
            val path = rest.substring(authorityEnd).ifEmpty { "/" }
            val userInfo = rest.substring(0, authorityEnd).substringBeforeLast('@', "")
            val authority = rest.substring(0, authorityEnd).substringAfterLast('@')
            val (host, port) = when {
                authority.startsWith('[') -> { // IPv6 literal
                    val close = authority.indexOf(']')
                    authority.substring(1, close) to authority.substring(close + 1).removePrefix(":").toIntOrNull()
                }
                ':' in authority -> authority.substringBefore(':') to authority.substringAfter(':').toIntOrNull()
                else -> authority to null
            }
            require(host.isNotEmpty()) { "No host in the RTSP address" }
            return RtspUrl(
                host = host,
                port = port ?: if (secure) SECURE_DEFAULT_PORT else DEFAULT_PORT,
                secure = secure,
                authority = authority,
                path = path,
                username = userInfo.takeIf { it.isNotEmpty() }?.substringBefore(':')?.percentDecoded(),
                password = userInfo.takeIf { ':' in it }?.substringAfter(':')?.percentDecoded(),
            )
        }

        private fun String.percentDecoded(): String {
            if ('%' !in this) return this
            val bytes = ArrayList<Byte>(length)
            var i = 0
            while (i < length) {
                val hex = if (this[i] == '%' && i + 2 <= lastIndex) substring(i + 1, i + 3).toIntOrNull(16) else null
                if (hex != null) {
                    bytes += hex.toByte()
                    i += 3
                } else {
                    this[i].toString().encodeToByteArray().forEach { bytes += it }
                    i++
                }
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
