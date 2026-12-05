package io.github.tiper.vigil.domain.diagnostics

/**
 * Takes what could point at someone's cameras out of a report's text: addresses, user names and
 * passwords, and the cameras' own names.
 */
class Redactor(names: Collection<String> = emptyList()) {
    // Longest first, so "Garage door" goes before "Garage" can split it.
    private val names = names.filter { it.length >= MIN_NAME }.distinct().sortedByDescending { it.length }

    operator fun invoke(text: String): String {
        var clean = URL.replace(text) { "${it.groupValues[1]}://<address>" }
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
