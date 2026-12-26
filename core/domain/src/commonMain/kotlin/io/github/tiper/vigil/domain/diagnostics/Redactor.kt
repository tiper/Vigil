package io.github.tiper.vigil.domain.diagnostics

/**
 * Takes what could point at someone's cameras out of a report's text: addresses, user names and
 * passwords, and the cameras' own names.
 */
class Redactor(names: Collection<String> = emptyList()) {
    // Longest first, so "Garage door" goes before "Garage" can split it.
    private val names = names.filter { it.length >= MIN_NAME }.distinct().sortedByDescending { it.length }

    operator fun invoke(text: String): String {
        // Sign-ins first, as one can hold what ends an address, with a mark an address runs through.
        // What's hidden already gets the mark too, so the address it's in still goes whole.
        var clean = URL.replace(withoutSignIns(text.replace(HIDDEN, MARK), MARK)) { "${it.groupValues[1]}://<address>${closing(it.value)}" }
            .replace(MARK, HIDDEN)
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

        /** In the private use area, so no text holds it. */
        const val MARK = "\uE000"

        /**
         * A scheme and all that follows it up to a space: host, user, password, path and query,
         * whatever they hold. The scheme can be already hidden, by the mark.
         */
        val URL = Regex("""(\b[a-zA-Z][a-zA-Z0-9+.-]*|$MARK)://\S+""")

        /** [address]'s last character, where it closes a bracket or quote opened before it, to keep. */
        fun closing(address: String): String {
            val last = address.last()
            val opened = when (last) {
                ')' -> '(' !in address
                ']' -> '[' !in address
                '>' -> '<' !in address
                '"', '\'' -> address.count { it == last } % 2 == 1
                else -> false
            }
            return if (opened) last.toString() else ""
        }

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
fun withoutSignIns(text: String): String = withoutSignIns(text, HIDDEN)

/** A line as the copied log keeps it: with no sign-ins and no home folders. */
internal fun forLog(text: String): String = withoutHomes(withoutSignIns(text))

internal fun withoutSignIns(text: String, mark: String): String =
    hidePathFields(QUERY_SIGN_IN.replace(USER_INFO.replace(text, "//")) { "${it.groupValues[1]}=$mark" }, mark)

internal const val HIDDEN = "<hidden>"

/**
 * Anywhere but a query, as in a path, a field runs to the next field that can follow a sign-in or
 * to a space, so a password with `_`, `&`, `/`, `#` or `_x=` in it goes whole: with no field after
 * it, it can't be told from the rest of the path, which goes too. One that follows `?`, `&` or `;`
 * is a query's and ends at `&` or `;`, `#` included, since an address a camera is given holds no fragment. This goes once through
 * [text], so any number of fields takes time in step with its length: a regex lookahead at each
 * character goes as deep in Kotlin/Native's engine as the value is long and crashes it.
 */
private fun hidePathFields(text: String, mark: String): String {
    val out = StringBuilder(text.length)
    var pos = 0
    // Where the word, the query field and the next field after the last one found start; each only
    // moves forward, so none is looked for twice.
    var wordEnd = -1
    var queryEnd = -1
    var nextField = -1
    while (true) {
        val name = PATH_SIGN_IN.find(text, pos) ?: break
        val start = name.range.last + 1
        if (wordEnd < start) wordEnd = text.endOf(start, SPACES)
        val inQuery = name.range.first > 0 && text[name.range.first - 1] in "?&;"
        if (inQuery && queryEnd < start) queryEnd = text.endOf(start, SPACES + '&' + ';')
        if (nextField < start) nextField = NEXT_FIELD.find(text, start)?.range?.first ?: text.length
        val end = minOf(if (inQuery) queryEnd else wordEnd, nextField)
        out.appendRange(text, pos, start)
        // An empty one, as `user=_password=…`, has nothing to hide.
        if (end > start) out.append(mark)
        pos = end
    }
    return out.appendRange(text, pos, text.length).toString()
}

private fun String.endOf(start: Int, ends: CharArray) = indexOfAny(ends, start).let { if (it < 0) length else it }

private val SPACES = charArrayOf(' ', '\t', '\n', '\r', '\u000B', '\u000C')

/** The names of the fields that carry a sign-in, where a camera takes it in its address. */
internal const val SIGN_IN_FIELDS = "user|usr|username|login|loginuse|loginpas|account|pass|password|passwd|pwd|psw|token|auth|key"

/**
 * Up to the last `@` before a `/`, so a password with an `@` in it goes whole. A query with an `@`
 * and no path before it loses the host as well, which is the safer way to be wrong.
 */
private val USER_INFO = Regex("""//[^/\s]*@""")

/**
 * A query's field runs to the next one, `/`, `?` and `#` included. Quotes and brackets go with it, since
 * a password can hold them, and a closing one after it is the lesser loss. One that holds an address
 * runs to a space, as the address would go, its scheme hidden already or not.
 */
private val QUERY_SIGN_IN = Regex("""(?<=[?&;])($SIGN_IN_FIELDS)=(?:[^&;\s]*://\S+|[^&;\s]+)""", RegexOption.IGNORE_CASE)

private val PATH_SIGN_IN = Regex("""(?<![A-Za-z0-9])($SIGN_IN_FIELDS)=""", RegexOption.IGNORE_CASE)

/** The names of the fields that follow a sign-in in a path, as `/user=…_password=…_channel=1_stream=0.sdp`. */
internal const val NEXT_FIELDS = "$SIGN_IN_FIELDS|channel|stream"

private val NEXT_FIELD = Regex("_(?:$NEXT_FIELDS)=", RegexOption.IGNORE_CASE)

/**
 * [text] with each home folder, named after the user's account, written as `~`, and the rest of its
 * path kept: `/Users/…`, `/home/…`, `C:\Users\…` and an iOS app's own. One right after a host, a
 * path's other folders or a word stays, as in a camera's `rtsp://…/home/live`, but one that starts
 * a query's value goes, as in `?file=/home/live`: for a log, taking out too much is the safer way
 * to be wrong. Not for stream paths, which [StreamPaths][io.github.tiper.vigil.domain.model.StreamPaths]
 * checks with [Redactor] and which start with `/`.
 */
fun withoutHomes(text: String): String = HOME.replace(text, "~")

/** A name as macOS and Linux allow it, up to what can follow a path in a message or a query's value. */
private const val NAME = """[^\\/\s"'<>|:*?)\],;&#]+"""

private const val UNIX_HOME = """(?:/Users|(?:/var)?/home)/$NAME"""

private const val WINDOWS_USERS = """[A-Za-z]:[\\/]+[Uu]sers[\\/]+"""

/**
 * A Windows name can hold spaces, quotes, brackets, `&` and `#`, so one runs to the `\` or `/`
 * after it, or to the `"` that closes a quoted folder, if there's one, else as [NAME] does. It
 * doesn't end in a space, so it doesn't run on through a sentence to a path after it. Escaped, as
 * in JSON, the separators come doubled.
 */
private const val WINDOWS_HOME = """$WINDOWS_USERS(?:[^\\/\r\n"<>|:*?]*[^\\/\s"<>|:*?](?=[\\/"])|$NAME)"""

/** As [WINDOWS_HOME], but a query's value: there `&` and `#` end it, so the rest of the query stays. */
private const val QUERY_WINDOWS_HOME = """(?<==)$WINDOWS_USERS(?:[^\\/\r\n"<>|:*?&#]*[^\\/\s"<>|:*?&#](?=[\\/"&#])|$NAME)"""

private const val IOS_HOME = """(?:/private)?/var/mobile/Containers/Data/Application/[0-9A-Fa-f-]{36}"""

/** Not right after what can come before a camera's path: a host, a bracket, another folder or a word. */
private val HOME = Regex("""(?<![\w.~\]-])(?:$UNIX_HOME|$QUERY_WINDOWS_HOME|$WINDOWS_HOME|$IOS_HOME)""")
