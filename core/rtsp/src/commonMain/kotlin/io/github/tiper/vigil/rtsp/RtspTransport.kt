package io.github.tiper.vigil.rtsp

/** A TCP connection to the camera. Each platform supplies its own (Ktor sockets, Node's `net`). */
interface RtspTransport {
    /** Reads up to [length] bytes into [buffer] at [offset]; returns how many, or -1 at the end of the stream. */
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int

    suspend fun write(bytes: ByteArray)

    fun close()
}

/** Opens [RtspTransport]s. */
fun interface RtspConnector {
    /**
     * @param secure over TLS.
     * @param certificate with [secure], the SHA-256 of the one certificate to accept, in hex; `null`
     * to accept what the platform trusts for [host]. Anything else fails with [RtspException.Reason.Untrusted].
     * @throws RtspException with [RtspException.Reason.Refused] or [RtspException.Reason.UnknownHost] where the platform can tell.
     */
    suspend fun connect(host: String, port: Int, secure: Boolean, certificate: String?): RtspTransport
}

/** @param certificate with [Reason.Untrusted], the SHA-256 of what the camera showed, in hex. */
class RtspException(message: String, val reason: Reason = Reason.Dropped, val certificate: String? = null) : Exception(message) {
    enum class Reason {
        /** No answer from the camera's address. */
        Unreachable,

        /** Something at the address answered that nothing listens on the port. */
        Refused,

        /** The camera's name couldn't be looked up. */
        UnknownHost,
        Unauthorized,

        /** The camera knows the user, but won't let them, or anyone for a while: 403. */
        Forbidden,

        /** The camera can't serve another viewer now: 453 and 503. */
        Busy,
        NotFound,
        Unsupported,
        Dropped,
        Untrusted,
    }

    companion object {
        fun untrusted(certificate: String) = RtspException("The camera's certificate isn't trusted", Reason.Untrusted, certificate)
    }
}

/** What an RTSP address offers, from [RtspClient.probe]. */
sealed interface RtspProbe {
    /** Video encoded as [codec] ("H264", "H265", …, as the camera names it). */
    data class Video(val codec: String, val width: Int?, val height: Int?) : RtspProbe

    /** The camera turned the user name and password down, or asked for some and got none. */
    data object Unauthorized : RtspProbe

    /** Nothing to play here: [status] is the camera's answer (usually 404). */
    data class NotFound(val status: Int) : RtspProbe
}
