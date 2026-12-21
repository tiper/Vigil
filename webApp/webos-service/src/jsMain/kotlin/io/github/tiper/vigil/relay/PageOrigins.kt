package io.github.tiper.vigil.relay

/**
 * The pages a [Relay] answers, by their `Origin`: any served from this machine, and [others] it was
 * started with. Every other website the user opens could otherwise have it open cameras on the
 * user's network, as a browser sends any page's plain-text POST without asking first.
 */
internal class PageOrigins(others: Collection<String>) {
    private val others = others.mapTo(HashSet()) { it.trimEnd('/').lowercase() }

    operator fun contains(origin: String?): Boolean =
        origin != null && (LOOPBACK.matches(origin) || origin.lowercase() in others)

    private companion object {
        val LOOPBACK = Regex("""https?://(localhost|127(\.\d{1,3}){3}|\[::1\])(:\d+)?""", RegexOption.IGNORE_CASE)
    }
}
