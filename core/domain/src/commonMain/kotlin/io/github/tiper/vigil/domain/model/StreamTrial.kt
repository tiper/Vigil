package io.github.tiper.vigil.domain.model

import kotlin.time.Duration

/** How a stream did when it was played for a few seconds, rather than what the camera says of it. */
sealed interface StreamTrial {
    /**
     * Whole pictures came.
     *
     * @param firstPicture how long the first one took, from connecting.
     * @param watched how long it was watched after that.
     * @param stalled how much of [watched] went by in gaps long enough to notice, as lost packets leave too.
     * @param isDecodable whether this device could decode one; `null` where it can't be tried.
     */
    data class Played(
        val codec: String,
        val width: Int?,
        val height: Int?,
        val framesPerSecond: Double,
        val bytesPerSecond: Long,
        val firstPicture: Duration,
        val watched: Duration,
        val stalled: Duration = Duration.ZERO,
        val isDecodable: Boolean? = null,
    ) : StreamTrial {
        val isSteady: Boolean get() = framesPerSecond > 0 && stalled * 2 < watched
    }

    /** The camera agreed to play it, and no picture came. */
    data object NoPicture : StreamTrial

    /** The camera has the stream but wouldn't play it, as when as many are watching as it takes. */
    data object Refused : StreamTrial

    /** The camera turned the sign-in down. */
    data object Unauthorized : StreamTrial

    /** The camera knows the sign-in and won't let it watch, or has locked it out for now. */
    data object Forbidden : StreamTrial

    /** The camera has no such stream. */
    data object NotFound : StreamTrial

    /** Video Vigil can't play; [codec] as the camera names it. */
    data class Unsupported(val codec: String) : StreamTrial

    /** Nothing answered at its address. */
    data object Unreachable : StreamTrial
}

/**
 * These streams, channel by channel, the best for full screen first and then the best for grids,
 * if any will do. What was seen to play comes before what the camera only says it has, and that
 * before what failed, which stays last for whoever wants it.
 */
fun List<DetectedStream>.bestFirst(): List<DetectedStream> = byChannel().flatMap { channel ->
    val ranked = channel.sortedWith(FULL_SCREEN)
    val full = ranked.first()
    val (grid, others) = ranked.drop(1).partition { it.suitsGridsBeside(full) }
    val fitting = grid.filter { it.pixels <= GRID_PIXELS }.sortedByDescending { it.pixels }
    val larger = grid.filter { it.pixels > GRID_PIXELS }.sortedBy { it.pixels }
    listOf(full.copy(isSubStream = false)) + (fitting + larger).map { it.copy(isSubStream = true) } + others.map { it.copy(isSubStream = false) }
}

private val DetectedStream.pixels: Int get() = (width ?: 0) * (height ?: 0)

private val DetectedStream.isDecodable: Boolean get() = (trial as? StreamTrial.Played)?.isDecodable != false

private val DetectedStream.standing: Int
    get() = when (trial) {
        is StreamTrial.Played -> if (!isDecodable) 1 else if (trial.isSteady) 4 else 3
        null -> 2
        StreamTrial.Refused -> 1
        else -> 0
    }

/** H.264 where nothing else tells two apart: the camera may be shared with a device that decodes nothing newer. */
private val FULL_SCREEN = compareByDescending<DetectedStream> { it.standing }
    .thenByDescending { it.pixels }
    .thenByDescending { (it.trial as? StreamTrial.Played)?.framesPerSecond ?: 0.0 }
    .thenByDescending { (it.trial as? StreamTrial.Played)?.codec == "H264" }

private fun DetectedStream.suitsGridsBeside(full: DetectedStream): Boolean {
    // One there was no time to try is taken at the camera's word, unless its main stream let that down.
    val plays = if (trial == null) full.trial == null || full.trial is StreamTrial.Played else standing == 4
    if (!plays || source::class != full.source::class) return false
    if (pixels == 0 || full.pixels == 0) return isSubStream
    if (pixels != full.pixels) return pixels < full.pixels
    val rate = (trial as? StreamTrial.Played)?.bytesPerSecond ?: return isSubStream
    return rate * 2 <= ((full.trial as? StreamTrial.Played)?.bytesPerSecond ?: 0)
}

/** 800 × 600: as much as a camera's place in a grid has use for, and several at once decode on an old phone. */
private const val GRID_PIXELS = 800 * 600

/**
 * Whether this stream can be offered as the camera's: it played, wasn't given the chance, or the
 * camera had it but no room to play it then. One that failed is only shown, never filled in.
 */
val DetectedStream.isWorking: Boolean
    get() = trial == null || trial is StreamTrial.Played || trial == StreamTrial.Refused
