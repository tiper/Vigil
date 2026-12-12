package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.data.network.connectFailure
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspProbe
import io.github.tiper.vigil.rtsp.VideoMedia
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.pictureSize
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What came while a stream played. Times are counted from connecting. */
internal class StreamWatch(clock: TimeSource) {
    private val opened = clock.markNow()

    /** The first picture, which a decoder can start from; `null` if none came. */
    var keyframe: VideoFrame? = null
        private set
    private var firstPicture = Duration.ZERO
    private var lastPicture = Duration.ZERO
    private var frames = 0
    private var bytes = 0L
    private var stalled = Duration.ZERO
    private var watched = Duration.ZERO

    val elapsed: Duration get() = opened.elapsedNow()

    fun add(frame: VideoFrame) {
        val now = elapsed
        if (keyframe == null) {
            // The first only starts the clock: how long it took is measured apart.
            keyframe = frame
            firstPicture = now
        } else {
            countGap(now)
            frames++
            bytes += frame.nals.sumOf { it.size }
        }
        lastPicture = now
    }

    /** Ends the watch at [at], counting the time since the last picture. */
    fun end(at: Duration) {
        countGap(at)
        watched = at - firstPicture
    }

    private fun countGap(now: Duration) {
        val gap = now - lastPicture
        if (gap > STALL) stalled += gap
    }

    fun played(isDecodable: Boolean?): StreamTrial.Played {
        val keyframe = checkNotNull(keyframe)
        val size = keyframe.sps?.let { runCatching { pictureSize(keyframe.codec, it) }.getOrNull() }
        val seconds = watched.toDouble(DurationUnit.SECONDS)
        fun rate(count: Double) = if (seconds > 0) count / seconds else 0.0
        return StreamTrial.Played(
            codec = keyframe.codec.name,
            width = size?.first,
            height = size?.second,
            framesPerSecond = rate(frames.toDouble()),
            bytesPerSecond = rate(bytes.toDouble()).toLong(),
            firstPicture = firstPicture,
            watched = watched,
            stalled = stalled,
            isDecodable = isDecodable,
        )
    }

    private companion object {
        /** Longer between pictures is a stall, even for a camera sending one a second. */
        val STALL = 1.5.seconds
    }
}

/**
 * Plays the stream for a few seconds and says how it did, which is told apart from the camera not
 * being there. `null` when that can't be told, as before its certificate is trusted.
 */
internal suspend fun RtspClient.tryOut(keyframes: KeyframeDecoder, clock: TimeSource = TimeSource.Monotonic): StreamTrial? {
    val watched = try {
        watch(clock)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return when ((e as? RtspException)?.reason) {
            // Refusals that may be a lockout: no other stream is asked for after either.
            RtspException.Reason.Unauthorized -> StreamTrial.Unauthorized
            RtspException.Reason.Forbidden -> StreamTrial.Forbidden
            RtspException.Reason.Busy -> StreamTrial.Refused
            RtspException.Reason.NotFound -> StreamTrial.NotFound
            RtspException.Reason.Untrusted -> null
            RtspException.Reason.Refused, RtspException.Reason.UnknownHost -> StreamTrial.Unreachable
            // No video Vigil plays, or a sign-in it doesn't know.
            RtspException.Reason.Unsupported -> when (val described = described()) {
                is RtspProbe.Video -> StreamTrial.Unsupported(described.codec)
                else -> StreamTrial.Refused
            }
            // Silence, from the camera or only from this stream of it.
            RtspException.Reason.Unreachable -> if (described() is RtspProbe.Video) StreamTrial.NoPicture else StreamTrial.Unreachable
            null -> if (e.connectFailure() == null) StreamTrial.Refused else StreamTrial.Unreachable
            else -> StreamTrial.Refused
        }
    }
    val keyframe = watched.keyframe ?: return StreamTrial.NoPicture
    // The camera has been let go of by now: it needn't wait for this device to decode.
    return watched.played(if (keyframes.isAvailable) keyframes.luma(keyframe) != null || keyframes.jpeg(keyframe) != null else null)
}

private suspend fun RtspClient.described(): RtspProbe? = catching { probe() }.getOrNull()

/**
 * Plays the video for a few seconds from its first picture, or until that has been waited for long
 * enough, then ends the session. One that stops after a picture came counts as stalled from then on.
 *
 * @throws Exception if the camera wouldn't play it.
 */
private suspend fun RtspClient.watch(clock: TimeSource): StreamWatch = coroutineScope {
    val watch = StreamWatch(clock)
    val started = CompletableDeferred<Unit>()
    val playing = launch {
        try {
            media(audio = false).collect {
                if (it is VideoMedia) {
                    watch.add(it.frame)
                    started.complete(Unit)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (watch.keyframe == null) throw e
        }
    }
    if (withTimeoutOrNull(FIRST_PICTURE) { started.await() } != null) delay(WATCH)
    val ended = watch.elapsed
    // Waits for the camera to be told, so the next connection isn't one too many.
    playing.cancelAndJoin()
    watch.end(ended)
    watch
}

/** Cameras start from their next keyframe, which some send only every several seconds. */
private val FIRST_PICTURE = 10.seconds
private val WATCH = 4.seconds
