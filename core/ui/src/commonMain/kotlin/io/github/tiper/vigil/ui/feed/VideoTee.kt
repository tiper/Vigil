package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.VideoFrame
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A feed's video frames, handed on to its decoder from the one collection of the feed a view
 * keeps, rather than the decoder collecting the feed a second time. Like the feed, it gives a
 * decoder that starts, or starts again, the frames since the latest keyframe first; and it never
 * waits for a slow one: past [BACKLOG] frames behind, the decoder's queue is dropped, and since
 * frames build on each other it waits for the next keyframe.
 */
internal class VideoTee {
    private val lock = Mutex()
    private val sinceKeyframe = ArrayList<VideoFrame>()

    /** Whether [sinceKeyframe] runs from a keyframe; a run too long to keep doesn't, until the next. */
    private var whole = false
    private var decoder: Channel<VideoFrame>? = null
    private var waitingForKeyframe = false

    suspend fun send(frame: VideoFrame) = lock.withLock {
        if (frame.isKeyframe) {
            sinceKeyframe.clear()
            whole = true
        }
        if (whole) {
            if (sinceKeyframe.size < BACKLOG) {
                sinceKeyframe += frame
            } else {
                sinceKeyframe.clear()
                whole = false
            }
        }
        val queue = decoder ?: return@withLock
        if (waitingForKeyframe && !frame.isKeyframe) return@withLock
        waitingForKeyframe = false
        if (queue.trySend(frame).isSuccess) return@withLock
        while (queue.tryReceive().isSuccess) Unit
        if (frame.isKeyframe) queue.trySend(frame) else waitingForKeyframe = true
    }

    /** For one decoder at a time: one that starts takes over from the last. */
    val frames: Flow<VideoFrame> = flow {
        val queue = Channel<VideoFrame>(BACKLOG)
        lock.withLock {
            decoder?.close()
            sinceKeyframe.forEach { queue.trySend(it) }
            decoder = queue
            // Without the keyframe they build on, the frames that come next are no use to it.
            waitingForKeyframe = !whole
        }
        try {
            for (frame in queue) emit(frame)
        } finally {
            withContext(NonCancellable) { lock.withLock { if (decoder === queue) decoder = null } }
        }
    }

    private companion object {
        /** Five seconds at 30 frames a second: past the keyframe interval of most cameras. */
        const val BACKLOG = 150
    }
}
