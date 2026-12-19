package io.github.tiper.vigil.domain.diagnostics

/**
 * Takes what could point at someone's cameras out of a report's text: addresses, user names and
 * passwords, and the cameras' own names.
 */
class Redactor(names: Collection<String> = emptyList()) {
    // Longest first, so "Garage door" goes before "Garage" can split it.
    private val names = names.filter { it.length >= MIN_NAME }.distinct().sortedByDescending { it.length }

    operator fun invoke(text: String): String {
        // Addresses first: a sign-in hidden inside one would end it early.
        var clean = withoutSignIns(URL.replace(text) { "${it.groupValues[1]}://<address>" })
        clean = EMAIL.replace(clean, "<email>")
        clean = MAC.replace(clean, "<mac>")
        clean = IPV4.replace(clean, "<address>")
        clean = IPV6.replace(clean, "<address>")
        for (name in names) clean = clean.replace(name, "<camera>", ignoreCase = true)
        return clean
    }

    private companion object {
        /** Shorter names are likely words in the message itself. */
        const val MIN_NAME = 3

        /** A scheme and all that follows it up to a space, quote or closing bracket: host, user, password, path and query. */
        val URL = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*)://(?:[^\s"'<>\[\]()]*\[[0-9a-fA-F:.%]+])?[^\s"'<>\[\]()]+""")
        val EMAIL = Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""")
        val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b""")
        /** Eight groups, or fewer around a "::", so clock times like 12:30:45 stay. */
        val IPV6 = Regex(
            """(?<![\w:])(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4}){7}|(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*)?::(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*)?)(?![\w:])""",
        )
        val MAC = Regex("""\b(?:[0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}\b""")
    }
}

/**
 * [text] with every user name and password taken out of the addresses in it, and the rest of them
 * kept: the part before the host, and fields as `?user=…&pwd=…` or `/user=…_password=…` that some
 * cameras take in the path or query, as [StreamPaths][io.github.tiper.vigil.domain.model.StreamPaths] fills them in.
 */
fun withoutSignIns(text: String): String =
    hidePathFields(QUERY_SIGN_IN.replace(USER_INFO.replace(text, "//")) { "${it.groupValues[1]}=<hidden>" })

/**
 * Anywhere but a query, as in a path, a field runs to the end of its segment or to the next
 * `_name=`, so a password with an underscore in it goes whole. That end is found here rather than
 * by a lookahead at each character, which goes as deep in Kotlin/Native's regex engine as the
 * value is long and crashes it on a long one.
 */
private fun hidePathFields(text: String): String = PATH_SIGN_IN.replace(text) { field ->
    val value = field.groupValues[2]
    val next = NEXT_FIELD.find(value)?.range?.first ?: value.length
    // An empty one, as `user=_password=…`, has nothing to hide.
    "${field.groupValues[1]}=" + (if (next > 0) "<hidden>" else "") + hidePathFields(value.substring(next))
}

/** The names of the fields that carry a sign-in, where a camera takes it in its address. */
internal const val SIGN_IN_FIELDS = "user|usr|username|login|loginuse|loginpas|account|pass|password|passwd|pwd|psw|token|auth|key"

/**
 * Up to the last `@` before a `/`, so a password with an `@` in it goes whole. A query with an `@`
 * and no path before it loses the host as well, which is the safer way to be wrong.
 */
private val USER_INFO = Regex("""//[^/\s]*@""")

/** A query's field runs to the next one, `/` and `?` included. */
private val QUERY_SIGN_IN = Regex("""(?<=[?&;])($SIGN_IN_FIELDS)=[^&;#\s"'<>\[\]]+""", RegexOption.IGNORE_CASE)

private val PATH_SIGN_IN = Regex("""(?<![A-Za-z0-9])($SIGN_IN_FIELDS)=([^/?&;#\s"'<>\[\]]+)""", RegexOption.IGNORE_CASE)

private val NEXT_FIELD = Regex("_[A-Za-z][A-Za-z0-9]*=")
