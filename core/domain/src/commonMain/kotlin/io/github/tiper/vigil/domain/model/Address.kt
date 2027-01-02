package io.github.tiper.vigil.domain.model

import io.github.tiper.vigil.domain.diagnostics.SIGN_IN_FIELDS

/**
 * What comes before the path or query of [address], after any scheme: its host, with any sign-in
 * and port. A password as pasted can hold a `?` or `#`, so those end it only after the last `@`,
 * unless a sign-in's field like `?user=` follows a host, as the `@` may then be in the field.
 */
fun authority(address: String): String =
    authorityBeforeFields(address) ?: AUTHORITY.find(address.substringAfter("://"))?.value.orEmpty()

private val AUTHORITY = Regex("""^(?:[^/]*@)?[^/?#]*""")

private fun authorityBeforeFields(address: String): String? = AUTHORITY_BEFORE_FIELDS.find(address.substringAfter("://"))?.value

/** A host, with any sign-in and port, whose path or query has a sign-in's field in it before any "@", like "192.0.2.5:80?user=". */
private val AUTHORITY_BEFORE_FIELDS = Regex("""^(?:[^/?#]*@)?(?:\[[^\]/?#]*\]|[^/?#@:]+)(?::\d+)?(?=[/?](?:[^@]*[/?&;])?(?:$SIGN_IN_FIELDS)=)""", RegexOption.IGNORE_CASE)

/** The host and any port from what the user typed, e.g. `http://192.168.1.20:8000/`. */
fun hostAndPort(address: String): Pair<String, Int?> {
    val authority = authority(address.trim()).substringAfterLast('@')
    if (authority.startsWith('[')) { // IPv6
        val host = authority.substringBefore(']').removePrefix("[")
        return host to authority.substringAfter("]:", "").toIntOrNull()
    }
    val port = authority.substringAfter(':', "").toIntOrNull()
    return authority.substringBefore(':') to port
}

/** The user name and password in a pasted address like `rtsp://admin:pass@10.0.0.5/live`, with or without its start, if it has them. */
fun signIn(address: String): Credentials? {
    val userInfo = authority(address.trim()).substringBeforeLast('@', "").takeIf { it.isNotEmpty() && ("://" in address || ':' in it) } ?: return null
    return Credentials(userInfo.substringBefore(':').percentDecoded(), userInfo.substringAfter(':', "").percentDecoded())
}

/**
 * A camera's [name], or only its host where the name is an address: Vigil once named cameras after
 * the one pasted for them, password included, and names go on notifications, widgets and files.
 * A recorder's channels keep the number that tells them apart.
 */
fun nameWithoutSignIn(name: String): String {
    val channel = CHANNEL.find(name)?.value.orEmpty()
    val address = name.removeSuffix(channel)
    // To the last "@", since a password as pasted can hold any of the marks that end a host.
    val host = hostAndPort(authorityBeforeFields(address) ?: address.substringAfterLast('@')).first
    val isAddress = "://" in address || BARE_QUERY_SIGN_IN.matches(address) || (BARE_SIGN_IN.matches(address) && ('.' in host || ':' in host))
    return if (isAddress) host.ifBlank { address.substringBefore("://") } + channel else name
}

/** An address without its scheme but with a sign-in, like "admin:secret@192.0.2.5". */
private val BARE_SIGN_IN = Regex("""[^\s:/]+:\S+@\S+""")

/** An address without its scheme but with a sign-in in its query, like "192.0.2.5?user=admin&pwd=secret", as Vigil once named cameras too. */
private val BARE_QUERY_SIGN_IN = Regex("""[^\s?]+\?(?:\S*[&;])?(?:$SIGN_IN_FIELDS)=\S*""", RegexOption.IGNORE_CASE)

private val CHANNEL = Regex("""\s\d+$""")

/**
 * The path in a pasted RTSP address, with any query, like `/Streaming/Channels/101` or `/?inst=1`;
 * `null` for a bare address.
 */
fun rtspPath(address: String): String? {
    val trimmed = address.trim()
    if (!trimmed.startsWith("rtsp://", ignoreCase = true) && !trimmed.startsWith("rtsps://", ignoreCase = true)) return null
    val path = trimmed.substringAfter("://").removePrefix(authority(trimmed)).takeUnless { it.startsWith('#') } ?: return null
    return (if (path.startsWith('?')) "/$path" else path).takeIf { it.length > 1 }
}

internal fun String.percentDecoded(): String = runCatching {
    if ('%' !in this) return this
    val bytes = ArrayList<Byte>(length)
    var i = 0
    while (i < length) {
        if (this[i] == '%' && i + 2 <= lastIndex) {
            bytes += substring(i + 1, i + 3).toInt(16).toByte()
            i += 3
        } else {
            this[i].toString().encodeToByteArray().forEach { bytes += it }
            i++
        }
    }
    bytes.toByteArray().decodeToString()
}.getOrDefault(this)

/**
 * This as a part of an address's path or query, with each character that could end it or mean
 * something else there percent-encoded. Letters, digits and `-._~!$'()*,:@` stay as they are.
 */
internal fun String.percentEncoded(): String {
    if (all { it in URL_SAFE }) return this
    return encodeToByteArray().joinToString("") { byte ->
        val code = byte.toInt() and 0xFF
        if (code.toChar() in URL_SAFE) code.toChar().toString() else "%" + code.toString(16).uppercase().padStart(2, '0')
    }
}

private val URL_SAFE = (('A'..'Z') + ('a'..'z') + ('0'..'9') + "-._~!$'()*,:@".toList()).toSet()

/** [host] as it goes in a URL: IPv6 addresses in brackets. */
fun urlHost(host: String): String = if (':' in host && !host.startsWith('[')) "[$host]" else host

const val HTTPS_PORT = 443

/** RTSP over TLS's usual port. */
const val RTSPS_PORT = 322

/**
 * Whether [address] is on HTTPS or RTSPS. Vigil guesses no plain address for a camera set up that
 * way, since a guess sends its password, and over plain HTTP or RTSP anyone on the network can read it.
 */
fun isSecure(address: String): Boolean = scheme(address.trim()) in SECURE_SCHEMES

private val SECURE_SCHEMES = setOf("https", "rtsps")

/**
 * The scheme of [address] in lower case, like `rtsp`, or empty where it has none. It keeps any
 * spaces before it, so trim first where those don't matter.
 */
fun scheme(address: String): String = address.substringBefore("://", "").lowercase()

/** The start of an RTSP address at [host] and [port], over RTSPS when [secure]. */
fun rtspBase(host: String, port: Int, secure: Boolean = false): String = "${if (secure) "rtsps" else "rtsp"}://${urlHost(host)}:$port"

/** A camera's web interface at [host] and [port], over HTTPS when [secure], leaving out the scheme's usual port. */
fun webUrl(host: String, port: Int, secure: Boolean = false): String {
    val scheme = if (secure) "https" else "http"
    return if (port == (if (secure) HTTPS_PORT else 80)) "$scheme://${urlHost(host)}" else "$scheme://${urlHost(host)}:$port"
}
