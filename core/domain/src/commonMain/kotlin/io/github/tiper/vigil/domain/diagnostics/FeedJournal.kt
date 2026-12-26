package io.github.tiper.vigil.domain.diagnostics

import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.hostAndPort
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
    /** Nobody watches the feed any more, so its connection is let go. */
    data class Closed(val feed: String) : FeedEvent
    data class Stopped(val feed: String, val failure: FeedFailure, val cause: String, val played: Duration, val lastPicture: Duration) : FeedEvent

    /** Pictures came again after [lasted] without one, longer than a viewer would let pass. */
    data class Stalled(val feed: String, val lasted: Duration) : FeedEvent
    data class DecoderStarted(val decoder: String, val width: Int, val height: Int) : FeedEvent
    data class DecoderFailed(val decoder: String, val cause: String) : FeedEvent
    data class DecoderReleased(val decoder: String, val showedPictures: Boolean) : FeedEvent

    /** How many watch this device's own camera. */
    data class Viewers(val count: Int) : FeedEvent

    /** This device moved to another network, once the burst of callbacks that says so settled. */
    data object NetworkMoved : FeedEvent
}

/**
 * The latest [FeedEvent]s, for Settings > Copy log. Kept in memory only, at most [capacity] of
 * them. An event that happens again within [FOLD] of the first, with nothing else about the same
 * [subject] in between, is counted on that one's line: a camera that keeps failing the same way,
 * or a wall that keeps starting the same decoders, doesn't push out what came before it, and a
 * state that came back after another is said again rather than folded above it.
 */
class FeedJournal(private val capacity: Int = CAPACITY, private val clock: Clock = Clock.System) {
    private class Entry(val event: FeedEvent, val first: Instant, val last: Instant = first, val times: Int = 1)

    private val entries = MutableStateFlow(emptyList<Entry>())

    fun record(event: FeedEvent) {
        val now = clock.now()
        entries.update { kept ->
            val same = kept.indexOfLast { it.event.subject == event.subject }.takeIf { it >= 0 && kept[it].event == event && now - kept[it].first < FOLD }
            if (same != null) {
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

/**
 * A name for the feed at [url] that's the same each time and doesn't print where it is or who signs
 * in: its scheme, its port and a 16-bit fingerprint of its host and path.
 */
fun feedLabel(url: String): String {
    val scheme = url.substringBefore("://", "").lowercase()
    val rest = url.substringAfter("://")
    val authority = rest.substringBefore('/').substringBefore('?')
    val (host, port) = hostAndPort(authority)
    val place = host.lowercase() + rest.removePrefix(authority)
    val fingerprint = (place.hashCode() and 0xFFFF).toString(16).padStart(4, '0')
    return "$scheme:${port ?: DEFAULT_PORTS[scheme] ?: "?"}#$fingerprint"
}

/** What went wrong, by its kind alone: its message can hold an address or a sign-in. */
fun cause(error: Throwable): String = error::class.simpleName ?: "Exception"

private val DEFAULT_PORTS = mapOf("rtsp" to 554, "rtsps" to 322, "http" to 80, "https" to 443)

/** What an event is about: a later event about the same thing ends a run of folding. */
private val FeedEvent.subject: String
    get() = when (this) {
        is FeedEvent.Connecting -> feed
        is FeedEvent.Connected -> feed
        is FeedEvent.Failed -> feed
        is FeedEvent.Closed -> feed
        is FeedEvent.Stopped -> feed
        is FeedEvent.Stalled -> feed
        // Starts and releases of the same decoder alternate as a wall moves on: each folds on its own.
        is FeedEvent.DecoderStarted -> "start $decoder"
        is FeedEvent.DecoderFailed -> "fail $decoder"
        is FeedEvent.DecoderReleased -> "release $decoder"
        is FeedEvent.Viewers -> "viewers"
        FeedEvent.NetworkMoved -> "network"
    }

private fun FeedEvent.describe(): String = when (this) {
    is FeedEvent.Connecting -> "$feed connecting"
    is FeedEvent.Connected -> "$feed first picture ${after.forLog()} after connecting (attempt $attempt)"
    is FeedEvent.Failed -> "$feed failed: $failure ($cause)"
    is FeedEvent.Closed -> "$feed closed, nobody watching"
    is FeedEvent.Stopped -> "$feed stopped: $failure ($cause) after playing ${played.forLog()}, last picture ${lastPicture.forLog()} before"
    is FeedEvent.Stalled -> "$feed no picture for ${lasted.forLog()}, then pictures again"
    is FeedEvent.DecoderStarted -> "decoder $decoder started, ${width}x$height"
    is FeedEvent.DecoderFailed -> "decoder $decoder failed: $cause"
    is FeedEvent.DecoderReleased -> "decoder $decoder released" + if (showedPictures) "" else " without showing a picture"
    is FeedEvent.Viewers -> "phone camera viewers: $count"
    FeedEvent.NetworkMoved -> "this device moved to another network"
}

/** "1.2 s" under ten seconds, "12 s" under a minute, then "3 min 4 s" and "2 h 5 min". */
private fun Duration.forLog(): String = when {
    this < 10.seconds -> ((inWholeMilliseconds + 50) / 100).let { "${it / 10}.${it % 10} s" }
    this < 1.minutes -> "$inWholeSeconds s"
    this < 1.hours -> "$inWholeMinutes min ${inWholeSeconds % 60} s"
    else -> "$inWholeHours h ${inWholeMinutes % 60} min"
}

/** "10:00:01.200", in UTC, always the same width: `Instant.toString()` leaves out a fraction of zero. */
internal fun Instant.timeOfDay(): String {
    val ms = toEpochMilliseconds().mod(86_400_000L)
    fun pad(n: Long, width: Int = 2) = n.toString().padStart(width, '0')
    return "${pad(ms / 3_600_000)}:${pad(ms / 60_000 % 60)}:${pad(ms / 1000 % 60)}.${pad(ms % 1000, 3)}"
}

/** GitHub takes at most 65,536 characters in an issue, and the log is pasted into one. */
const val COPIED_LOG_LIMIT = 60_000

/**
 * What Settings > Copy log copies: the version, the [feeds] journal, then the [notes], each line
 * [withoutSignIns] and [withoutHomes] once more, whoever wrote it, as the log is pasted into public issues. When it's too long for an issue, the
 * part with more lines left loses its oldest, until it fits.
 */
fun copiedLog(
    version: String?,
    feeds: List<String> = FeedJournal.shared.lines(),
    notes: List<String> = Diagnostics.recent,
): String {
    val feeds = feeds.mapTo(mutableListOf()) { withoutHomes(withoutSignIns(it)) }
    val notes = notes.mapTo(mutableListOf()) { withoutHomes(withoutSignIns(it)) }
    val lines = { listOf("Vigil ${version.orEmpty()}", "Feeds (UTC):") + feeds + "Notes (UTC):" + notes }
    // Each line and the line break after it; the last has none, which leaves a character to spare.
    var length = lines().sumOf { it.length + 1 }
    // From whichever has more lines left, so neither empties for the other.
    while (length > COPIED_LOG_LIMIT && (feeds.isNotEmpty() || notes.isNotEmpty())) {
        length -= (if (notes.size >= feeds.size) notes else feeds).removeAt(0).length + 1
    }
    return lines().joinToString("\n")
}
