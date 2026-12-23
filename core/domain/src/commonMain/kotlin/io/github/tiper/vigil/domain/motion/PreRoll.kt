package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration

/** The last [span] of a video or a little more, or what [Backlog] has room for, always from a keyframe. */
internal class PreRoll(private val span: Duration) {
    private val kept = Backlog(VideoFrame::isKeyframe, VideoFrame::footprint)

    val frames: List<VideoFrame> get() = kept.pieces.toList()

    fun add(frame: VideoFrame) {
        // A new connection starts its clock again, and what came before can't lead up to it.
        if (kept.pieces.lastOrNull()?.let { frame.timestamp < it.timestamp } == true) kept.clear()
        // A camera that stops sending keyframes, or stops its clock, would grow it forever.
        if (kept.pieces.size >= MAX_FRAMES) kept.clear()
        kept.add(frame)
        if (frame.isKeyframe) dropOld(frame.timestamp - span.inWholeMilliseconds * RTP_TICKS_PER_MS)
    }

    /** Keeps the newest keyframe at or before [start], so that at least [span] is there. */
    private fun dropOld(start: Long) = kept.dropFirst(kept.pieces.indexOfLast { it.isKeyframe && it.timestamp <= start })

    companion object {
        /** A minute at 60 frames a second: a real camera sends a keyframe long before. */
        const val MAX_FRAMES = 3_600
    }
}

/** The clock of [VideoFrame.timestamp]. */
internal const val RTP_TICKS_PER_MS = 90L
