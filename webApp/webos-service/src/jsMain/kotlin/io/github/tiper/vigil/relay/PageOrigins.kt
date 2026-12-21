package io.github.tiper.vigil.relay

/**
 * The pages a [Relay] answers, by their `Origin`: any served from this machine, and [others] it was
 * started with. Every other website the user opens could otherwise have it open cameras on the
 * user's network, as a browser sends any page's plain-text POST without asking first.
 */
internal class PageOrigins(others: Collection<String>) {
    // Read as the browser writes an Origin, so https://vigil.example:443/ still matches.
    private val others = others.mapTo(HashSet()) { address ->
        (js("new (require('url').URL)(address)").origin as String).also {
            // A file's or a sandboxed page's origin, which every one of them sends.
            require(it != "null") { "$address has no origin of its own to let in" }
        }
    }

    operator fun contains(origin: String?): Boolean =
        origin != null && (LOOPBACK.matches(origin) || origin in others)

    private companion object {
        val LOOPBACK = Regex("""https?://(localhost|127(\.\d{1,3}){3}|\[::1\])(:\d+)?""", RegexOption.IGNORE_CASE)
    }
}
