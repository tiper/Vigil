package io.github.tiper.vigil.rtsp

/**
 * Where the RTSP client says what it's doing, for a log the user can send when a camera won't
 * play. The app sets [sink]. Sign-ins never reach it: the client writes its addresses without them,
 * and never writes the Authorization header. In case the camera's own text holds them, the user name
 * and password before an address's host go too, and so do the client's own ones, as they are or
 * percent-encoded: a long one wherever a line holds it, a short one only as a field's or a path
 * part's whole value.
 */
object RtspLog {
    var sink: ((String) -> Unit)? = null

    /** Says [message], with each of [secrets] hidden: put in a path as they are, they can hold any character. */
    internal fun log(vararg secrets: String?, message: () -> String) {
        val sink = sink ?: return
        val line = message()
        // Every secret is looked for in the line as it is, repeats that overlap too, and so is the
        // user name and password before a host. Where they overlap, as a user name that a password
        // goes on from, or a password that runs past another sign-in's `@`, they go as one.
        val signIns = USER_INFO.findAll(line).map { it.range.first + 2..it.range.last }.toSet()
        // The client's own placeholders, as `{user}`, stay even when a sign-in is one of their words,
        // unless it's spelled with their braces, and so may be one the camera echoes. Not a field's
        // name before one, which may be anything the camera wrote.
        val placeholders = PLACEHOLDER.findAll(line).map { it.range }.toList()
        val found = (secrets.filterNotNull().filter { it.isNotEmpty() }.flatMap { secret ->
            val pattern = pattern(secret)
            val kept = if ('{' in secret || '}' in secret) emptyList() else placeholders
            generateSequence(pattern.find(line)) { pattern.find(line, it.range.first + 1) }.map { it.range }
                .filterNot { range -> kept.any { range.first >= it.first && range.last <= it.last } }
        } + signIns).sortedBy { it.first }
        val hidden = StringBuilder(line.length)
        var start = 0
        // Where the last hidden span ends; one that starts there or before only makes it longer.
        var end = -1
        fun hide() {
            // A sign-in before a host goes with nothing in its place, as it always has.
            if (end >= 0) hidden.append(if (start..<end in signIns) "" else "<hidden>")
        }
        for (range in found) {
            if (range.first > end) {
                hide()
                hidden.appendRange(line, maxOf(end, 0), range.first)
                start = range.first
            }
            end = maxOf(end, range.last + 1)
        }
        hide()
        sink(hidden.appendRange(line, maxOf(end, 0), line.length).toString())
    }

    /**
     * [secret] with each character as it is or percent-encoded, in either case, as an address can
     * hold it. A short one goes only as a field's or a path segment's whole value, up to the next
     * field, the line's end or the `, ` between headers: anywhere, it's likely part of the message itself.
     */
    private fun pattern(secret: String): Regex {
        val chars = buildString {
            var i = 0
            while (i < secret.length) {
                val size = if (secret[i].isHighSurrogate() && i + 1 < secret.length) 2 else 1
                val char = secret.substring(i, i + size)
                val encoded = char.encodeToByteArray().joinToString("") { byte ->
                    "%" + (byte.toInt() and 0xFF).toString(16).padStart(2, '0').map { if (it.isLetter()) "[${it.uppercaseChar()}$it]" else "$it" }.joinToString("")
                }
                // Encoded first, so a secret that looks encoded, as `%25`, goes whole when it's encoded.
                append("(?:").append(encoded).append('|').append(Regex.escape(char)).append(')')
                i += size
            }
        }
        return Regex(if (secret.length >= MIN_SECRET) chars else "(?<=[=/])$chars(?=[_&;/?#\\s]|,\\s|$)")
    }

    /** A placeholder for a sign-in, as the client writes it in an address. */
    private val PLACEHOLDER = Regex("""\{(?:user|password)\}""")

    /** Shorter ones, however they're spelled, are likely parts of the message itself. */
    private const val MIN_SECRET = 3

    /**
     * Up to the last `@` before a `/`, so a password with an `@` in it goes whole. The same as
     * core:domain's `withoutSignIns`, which this module can't see.
     */
    private val USER_INFO = Regex("""//[^/\s]*@""")
}
