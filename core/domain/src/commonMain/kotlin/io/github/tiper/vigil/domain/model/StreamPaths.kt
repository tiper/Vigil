package io.github.tiper.vigil.domain.model

import io.github.tiper.vigil.domain.diagnostics.Redactor
import io.github.tiper.vigil.domain.diagnostics.NEXT_FIELDS
import io.github.tiper.vigil.domain.diagnostics.SIGN_IN_FIELDS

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
    /** [main] at [host], signed in as [credentials] where it asks for that, over RTSPS when [secure]. */
    fun mainUrl(host: String, port: Int, credentials: Credentials?, secure: Boolean = false): String = url(main, host, port, credentials, secure)

    fun subUrl(host: String, port: Int, credentials: Credentials?, secure: Boolean = false): String? = sub?.let { url(it, host, port, credentials, secure) }

    /** The sign-in goes percent-encoded, so a `&` or `#` in a password can't end its field or the address. */
    private fun url(path: String, host: String, port: Int, credentials: Credentials?, secure: Boolean): String =
        rtspBase(host, port, secure) + path
            .replace(USER, credentials?.username.orEmpty().percentEncoded(SIGN_IN_KEPT))
            .replace(PASSWORD, credentials?.password.orEmpty().percentEncoded(SIGN_IN_KEPT))
            .replace(HOST, host)

    companion object {
        const val USER = "{user}"
        const val PASSWORD = "{password}"
        const val HOST = "{host}"

        /**
         * The paths of a camera's RTSP [url] and [subUrl], with its address and sign-in taken out:
         * [credentials], and any given in either address. `null` for one that isn't RTSP, or that
         * may still hold something of the camera's, as a password Vigil can't tell the end of.
         */
        fun of(url: String, subUrl: String?, credentials: Credentials?): StreamPaths? {
            val signIns = listOfNotNull(credentials, signIn(url), subUrl?.let(::signIn))
            val main = parse(url, signIns) ?: return null
            val sub = subUrl?.takeIf { it.isNotBlank() }?.let { sub ->
                // A grid stream that isn't RTSP is left out; one that isn't clean leaves out both.
                if (!sub.isRtsp()) null else parse(sub, signIns) ?: return null
            }?.takeIf { it.second == main.second }
            return StreamPaths(main.first, sub?.first, main.second.takeIf { it != CameraBrand.DEFAULT_RTSP_PORT })
        }

        /** [url]'s path and port, made general; `null` for an address that isn't RTSP or isn't clean. */
        private fun parse(url: String, signIns: List<Credentials>): Pair<String, Int>? {
            val trimmed = url.trim()
            if (!trimmed.isRtsp()) return null
            val (host, port) = hostAndPort(trimmed)
            if (host.isEmpty()) return null
            return general(rtspPath(trimmed) ?: "/", host, signIns)?.let { it to (port ?: CameraBrand.DEFAULT_RTSP_PORT) }
        }

        /**
         * [path] with any sign-in, and the camera's own address, swapped for placeholders; `null`
         * unless nothing of them is left, and nothing else that points at a device.
         */
        private fun general(path: String, host: String, signIns: List<Credentials>): String? {
            // However the camera asks for them, first, so a field below can't cut one in half. As
            // typed or percent-encoded, as Vigil fills them in.
            val typed = signIns.map { it.password }.filter { it.length >= MIN_SECRET }
            val hidden = found(path, typed.flatMap { listOf(it, it.percentEncoded(SIGN_IN_KEPT)) }.toSet())
            // One written any other way may be only partly found, as when it starts with another.
            if (!allWithin(path, typed, hidden)) return null
            var general = withPlaceholder(path, hidden)
            val users = signIns.map { it.username }.filter { it.length >= MIN_SECRET }.flatMap { listOf(it, it.percentEncoded(SIGN_IN_KEPT)) }.toSet()
            general = SEGMENT.replace(general) { if (it.value in users && it.value != PASSWORD) USER else it.value }
            // The camera's own address, where it's the whole of a part, as some relays take it. A
            // one-word name can't be told from a word of the path, as Dahua's `/cam/` is.
            if (host.any { it == '.' || it == ':' }) general = Regex("(?<![^/?&=;_])${Regex.escape(host)}(?![^/?&=;_])").replace(general, HOST)
            // One that holds another address can't be told from the rest of the query.
            if (QUERY_FIELD.findAll(general).any { "://" in it.value }) return null
            // A query's field ends where the next begins, and is taken out whole.
            general = QUERY_FIELD.replace(general) { match -> match.groupValues[1] + "=" + placeholder(match.groupValues[1]) }
            // One within the path may run on past an underscore, so only one already taken out will do.
            if (PATH_FIELD.findAll(general).any { it.groupValues[2] !in setOf("", USER, PASSWORD) }) return null
            val left = general.replace(USER, "").replace(PASSWORD, "").replace(HOST, "")
            // Percent-encoded any other way than Vigil's, which can't be swapped: the camera takes it
            // as it was given. One that can't be decoded may hide one.
            val decoded = left.percentDecoded()
            if ('%' in left && decoded == left) return null
            if (signIns.flatMap { listOf(it.username, it.password) }.any { it.isNotEmpty() && (it in left || it in decoded) }) return null
            // The fields filled in go whole for this, so an empty one can't seem to run on.
            val bare = FILLED_FIELD.replace(general, "").replace(USER, "").replace(PASSWORD, "").replace(HOST, "")
            if (Redactor()(bare) != bare) return null
            return general
        }

        /** Where each of [secrets] is in [path], with ones that overlap made one. */
        private fun found(path: String, secrets: Set<String>): List<IntRange> {
            val all = secrets.flatMap { secret ->
                generateSequence(path.indexOf(secret).takeIf { it >= 0 }) { path.indexOf(secret, it + 1).takeIf { it >= 0 } }
                    .map { it..<it + secret.length }
            }.sortedBy { it.first }
            val merged = mutableListOf<IntRange>()
            for (range in all) {
                val last = merged.lastOrNull()
                if (last != null && range.first <= last.last) merged[merged.lastIndex] = last.first..maxOf(last.last, range.last) else merged += range
            }
            return merged
        }

        /**
         * Whether each of [secrets] in [path], however its characters are percent-encoded, lies
         * wholly within one of [hidden].
         */
        private fun allWithin(path: String, secrets: List<String>, hidden: List<IntRange>): Boolean {
            // The path's bytes, decoded, each with the part of the path it came from.
            val bytes = ArrayList<Byte>(path.length)
            val from = ArrayList<IntRange>(path.length)
            var i = 0
            while (i < path.length) {
                val hex = if (path[i] == '%' && i + 2 < path.length) path.substring(i + 1, i + 3).toIntOrNull(16) else null
                val size = when {
                    hex != null -> 3
                    path[i].isHighSurrogate() && i + 1 < path.length -> 2
                    else -> 1
                }
                val part = i..<i + size
                if (hex != null) bytes += hex.toByte() else path.substring(part).encodeToByteArray().forEach { bytes += it }
                while (from.size < bytes.size) from += part
                i += size
            }
            return secrets.all { secret ->
                val wanted = secret.encodeToByteArray()
                (0..bytes.size - wanted.size).filter { start -> wanted.indices.all { bytes[start + it] == wanted[it] } }.all { start ->
                    val span = from[start].first..from[start + wanted.size - 1].last
                    hidden.any { span.first >= it.first && span.last <= it.last }
                }
            }
        }

        /** [path] with each of [hidden] swapped for [PASSWORD]. */
        private fun withPlaceholder(path: String, hidden: List<IntRange>): String {
            val out = StringBuilder(path.length)
            var end = 0
            for (range in hidden) {
                out.appendRange(path, end, range.first).append(PASSWORD)
                end = range.last + 1
            }
            return out.appendRange(path, end, path.length).toString()
        }

        private fun String.isRtsp() = trim().let { it.startsWith("rtsp://", ignoreCase = true) || it.startsWith("rtsps://", ignoreCase = true) }

        private fun placeholder(field: String) = if (field.lowercase() in USER_FIELDS) USER else PASSWORD

        private val USER_FIELDS = setOf("user", "usr", "username", "login", "loginuse", "account")

        /** `?user=admin&pwd=…` and the like. */
        private val QUERY_FIELD = Regex("(?<=[?&;])($SIGN_IN_FIELDS)=[^&;#]*", RegexOption.IGNORE_CASE)

        /** `/user=admin_password=…`, as some recorders take it. */
        private val PATH_FIELD = Regex("(?<=[/_.])($SIGN_IN_FIELDS)=([^&_/;?]*)", RegexOption.IGNORE_CASE)

        private val SEGMENT = Regex("[^/?&=;_.]+")

        /**
         * A sign-in field that holds nothing but a placeholder, so one a password runs on past stays:
         * after it, only the next field a sign-in can have, as `_channel=1`, or a query's mark. Not a
         * `/`, which a password can hold.
         */
        private val FILLED_FIELD = Regex("(?<![A-Za-z0-9])(?:$SIGN_IN_FIELDS)=(?:${Regex.escape(USER)}|${Regex.escape(PASSWORD)})(?=_(?:$NEXT_FIELDS)=|[&;?#]|$)", RegexOption.IGNORE_CASE)

        private const val MIN_SECRET = 3

        /** What a filled-in sign-in keeps as it is, besides letters, digits and `-._~`: nothing a path or query field ends at. */
        private const val SIGN_IN_KEPT = "!$'()*,:@"
    }
}
