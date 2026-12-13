package io.github.tiper.vigil.domain.diagnostics

import io.github.tiper.vigil.domain.model.FeedFailure
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Something a camera's feed, a decoder or the network did that says, hours later, why a picture
 * froze: changes of state and things that went wrong, never every picture. Feeds are named by
 * [feedLabel], causes by [cause], so none holds an address, a user name or a password.
 */
sealed interface FeedEvent {
    data class Connecting(val feed: String) : FeedEvent
    data class Connected(val feed: String, val after: Duration, val attempt: Int) : FeedEvent
    data class Failed(val feed: String, val failure: FeedFailure, val cause: String) : FeedEvent
    data class Stopped(val feed: String, val failure: FeedFailure, val cause: String, val played: Duration, val lastPicture: Duration) : FeedEvent

    /** Pictures came again after [lasted] without one, longer than a viewer would let pass. */
    data class Stalled(val feed: String, val lasted: Duration) : FeedEvent
    data class DecoderStarted(val decoder: String, val width: Int, val height: Int) : FeedEvent
    data class DecoderFailed(val decoder: String, val cause: String) : FeedEvent
    data class DecoderReleased(val decoder: String, val showedPictures: Boolean) : FeedEvent

    /** How many watch this device's own camera. */
    data class Viewers(val count: Int) : FeedEvent

    /** The way this device reaches the network now, by kind alone: "Wi-Fi, VPN", "none". */
    data class NetworkChanged(val transports: String) : FeedEvent
}

/**
 * The latest [FeedEvent]s, for Settings > Copy log. Kept in memory only, at most [capacity] of
 * them. An event that happens again within [FOLD] of the first is counted on that one's line, so a
 * camera that keeps failing the same way, or a wall that keeps starting the same decoders, doesn't
 * push out what came before it.
 */
class FeedJournal(private val capacity: Int = CAPACITY, private val clock: Clock = Clock.System) {
    private class Entry(val event: FeedEvent, val first: Instant, val last: Instant = first, val times: Int = 1)

    private val entries = MutableStateFlow(emptyList<Entry>())

    fun record(event: FeedEvent) {
        val now = clock.now()
        entries.update { kept ->
            val same = kept.indexOfLast { it.event == event && now - it.first < FOLD }
            if (same >= 0) {
                kept.toMutableList().apply { this[same] = Entry(event, this[same].first, now, this[same].times + 1) }
            } else {
                (kept + Entry(event, now)).takeLast(capacity)
            }
        }
    }

    /** Oldest first, one line each, times in UTC like the rest of the log. */
    fun lines(): List<String> = entries.value.map { entry ->
        val repeated = if (entry.times > 1) ", ${entry.times} times, last at ${entry.last.timeOfDay()}" else ""
        "${entry.first.timeOfDay()} ${entry.event.describe()}$repeated"
    }

    companion object {
        const val CAPACITY = 300
        val FOLD: Duration = 10.minutes

        /** The app's own journal. */
        val shared = FeedJournal()
    }
}

/** A name for the feed at [url] that's the same each time and says nothing of where it is or who signs in: its scheme, its port and a fingerprint. */
fun feedLabel(url: String): String {
    val scheme = url.substringBefore("://", "").lowercase()
    val rest = url.substringAfter("://")
    val authority = rest.substringBefore('/').substringBefore('?').substringAfterLast('@')
    val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    val port = authority.removePrefix(host).removePrefix(":").toIntOrNull() ?: DEFAULT_PORTS[scheme]
    val place = host.lowercase() + rest.removePrefix(rest.substringBefore('/').substringBefore('?'))
    val fingerprint = (place.hashCode() and 0xFFFF).toString(16).padStart(4, '0')
    return "$scheme:${port ?: "?"}#$fingerprint"
}

/** What went wrong, by its kind alone: its message can hold an address or a sign-in. */
fun cause(error: Throwable): String = error::class.simpleName ?: "Exception"

private val DEFAULT_PORTS = mapOf("rtsp" to 554, "rtsps" to 322, "http" to 80, "https" to 443)

private fun FeedEvent.describe(): String = when (this) {
    is FeedEvent.Connecting -> "$feed connecting"
    is FeedEvent.Connected -> "$feed first picture ${after.forLog()} after connecting (attempt $attempt)"
    is FeedEvent.Failed -> "$feed failed: $failure ($cause)"
    is FeedEvent.Stopped -> "$feed stopped: $failure ($cause) after playing ${played.forLog()}, last picture ${lastPicture.forLog()} before"
    is FeedEvent.Stalled -> "$feed no picture for ${lasted.forLog()}, then pictures again"
    is FeedEvent.DecoderStarted -> "decoder $decoder started, ${width}x$height"
    is FeedEvent.DecoderFailed -> "decoder $decoder failed: $cause"
    is FeedEvent.DecoderReleased -> "decoder $decoder released" + if (showedPictures) "" else " without showing a picture"
    is FeedEvent.Viewers -> "phone camera viewers: $count"
    is FeedEvent.NetworkChanged -> "network: $transports"
}

/** "1.2 s" under ten seconds, "12 s" under a minute, then "3 min 4 s" and "2 h 5 min". */
private fun Duration.forLog(): String = when {
    this < 10.seconds -> ((inWholeMilliseconds + 50) / 100).let { "${it / 10}.${it % 10} s" }
    this < 1.minutes -> "$inWholeSeconds s"
    this < 1.hours -> "$inWholeMinutes min ${inWholeSeconds % 60} s"
    else -> "$inWholeHours h ${inWholeMinutes % 60} min"
}

private fun Instant.timeOfDay(): String {
    val ms = toEpochMilliseconds().mod(86_400_000L)
    fun two(n: Long) = n.toString().padStart(2, '0')
    return "${two(ms / 3_600_000)}:${two(ms / 60_000 % 60)}:${two(ms / 1000 % 60)}.${(ms % 1000).toString().padStart(3, '0')}"
}

/** GitHub takes at most 65,536 characters in an issue, and the log is pasted into one. */
const val COPIED_LOG_LIMIT = 60_000

/**
 * What Settings > Copy log copies: the version, the [feeds] journal, then the [notes]. When it's
 * too long for an issue, each part loses its oldest lines, the notes first, as they're the longer.
 */
fun copiedLog(
    version: String?,
    feeds: List<String> = FeedJournal.shared.lines(),
    notes: List<String> = Diagnostics.recent,
): String {
    var feedsFrom = 0
    var notesFrom = 0
    fun text() = (listOf("Vigil ${version.orEmpty()}", "Feeds (UTC):") + feeds.drop(feedsFrom) + "Notes (UTC):" + notes.drop(notesFrom)).joinToString("\n")
    var length = text().length
    while (length > COPIED_LOG_LIMIT) {
        // From whichever has more lines left, so neither empties for the other.
        length -= if (notesFrom < notes.size && (notes.size - notesFrom) >= (feeds.size - feedsFrom)) {
            notes[notesFrom++].length + 1
        } else {
            feeds[feedsFrom++].length + 1
        }
    }
    return text()
}
