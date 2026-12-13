package io.github.tiper.vigil.domain.diagnostics

/**
 * A crash, written down. It stays on the device until the user files it as a public GitHub issue
 * or lets it go, so it's [Redactor]-cleaned before the user sees it.
 */
object CrashReport {
    /** Where a report becomes an issue, through the crash form in `.github/ISSUE_TEMPLATE/crash.yml`. */
    const val NEW_ISSUE = "https://github.com/tiper/Vigil/issues/new?template=crash.yml"

    /** Longer addresses fail on GitHub and in some browsers. */
    const val MAX_URL = 8_000

    /** The steps before the crash that make it into the report. */
    private const val STEPS = 40

    /**
     * What happened, as is: it holds camera details until [Redactor] cleans it.
     *
     * @param trace the error and where it happened, as a stack trace prints them.
     */
    fun describe(trace: String, version: String?, platform: String, steps: List<String>): String = buildString {
        appendLine("Vigil ${version ?: "(built from source)"} on $platform")
        appendLine()
        appendLine(trace.trimEnd())
        val last = steps.takeLast(STEPS)
        if (last.isNotEmpty()) {
            appendLine()
            appendLine("Last steps:")
            last.forEach { appendLine(it) }
        }
    }.trimEnd()

    /** The issue's title: the error's type, which is what tells crashes apart. */
    fun title(report: String): String {
        val error = report.lineSequence().drop(2).firstOrNull()?.substringBefore(':')?.substringAfterLast('.')?.trim()
        return "Crash: ${error?.takeIf { it.isNotEmpty() } ?: "unknown"}"
    }

    /** A new issue with [report] filled in, cut from the end when the address would be too long. */
    fun issueUrl(report: String): String {
        val start = "$NEW_ISSUE&title=${urlEncoded(title(report))}&report="
        val cut = "\n(cut)"
        val full = urlEncoded(report)
        if (start.length + full.length <= MAX_URL) return start + full
        val room = MAX_URL - start.length - urlEncoded(cut).length
        val kept = StringBuilder()
        var length = 0
        for (c in report) {
            val encoded = urlEncoded(c.toString())
            if (length + encoded.length > room) break
            kept.append(c)
            length += encoded.length
        }
        // A lone half of a surrogate pair would encode as garbage.
        if (kept.isNotEmpty() && kept.last().isHighSurrogate()) kept.setLength(kept.length - 1)
        return start + urlEncoded(kept.toString() + cut)
    }
}

/** Where the last crash's report waits for the user. */
interface CrashRepository {
    /** Called as the app goes down, so it writes before returning. */
    fun keep(report: String)

    /** The last crash's report, cleaned of camera details; `null` if there's none waiting. */
    suspend fun waiting(): String?

    suspend fun forget()
}

/** [text] as it goes in a URL's query, every byte but the unreserved ones escaped. */
internal fun urlEncoded(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val c = byte.toInt() and 0xFF
        if (c.toChar().isLetterOrDigit() && c < 0x80 || c.toChar() in "-._~") {
            append(c.toChar())
        } else {
            append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }
}

private const val HEX = "0123456789ABCDEF"
