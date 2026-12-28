package io.github.tiper.vigil.domain.motion

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Saves a short video of each motion event, starting a little before it: by the time motion is
 * spotted, what set it off has often happened. Works on the grid's lighter stream, which is
 * likelier to be connected already.
 */
@Inject
class MotionClips(
    private val feeds: CameraFeedRepository,
    private val media: MediaRepository,
    private val events: MotionEventRepository,
    private val unsaved: UnsavedRecordingRepository,
) {
    /** Whether [camera] can have clips: its video has to reach Vigil as it was encoded, and somewhere to go. */
    fun canKeep(camera: Camera): Boolean = media.isRecordingSupported && camera.source is StreamSource.Rtsp

    /** Follows [camera] until cancelled, saving a clip for each event id that arrives in [wanted]. */
    suspend fun keep(camera: Camera, wanted: ReceiveChannel<String>) {
        while (true) {
            catching { return follow(camera, wanted) }
            // A full disk, say: detection carries on without clips for a while.
            delay(RETRY)
        }
    }

    private suspend fun follow(camera: Camera, wanted: ReceiveChannel<String>) {
        val preRoll = PreRoll(PRE_ROLL)
        var clip: Clip? = null
        try {
            feeds.encodedFrames(camera.forPreview()).filterIsInstance<CameraFeed.Video>().collect { item ->
                val frame = item.frame
                preRoll.add(frame)
                val open = clip
                if (open == null) {
                    clip = wanted.tryReceive().getOrNull()?.let { start(camera, it, preRoll, frame) }
                } else if (!open.add(frame)) {
                    clip = null
                    open.save()
                }
            }
        } finally {
            clip?.save()
        }
    }

    private suspend fun start(camera: Camera, event: String, preRoll: PreRoll, now: VideoFrame): Clip {
        val recording = media.startRecording(camera.name, camera.orientation)
        try {
            preRoll.frames.forEach { recording.addVideo(it) }
        } catch (e: Throwable) {
            withContext(NonCancellable) { catching { recording.discard() } }
            throw e
        }
        return Clip(event, recording, now.timestamp..now.timestamp + POST_ROLL.inWholeMilliseconds * RTP_TICKS_PER_MS)
    }

    private inner class Clip(private val event: String, private val recording: Recording, private val span: LongRange) {
        private var added = 0

        /**
         * @return whether there's room for more: a reconnection restarts the clock, which ends the
         * clip too. The frames are counted for a clock that stands still, which never would.
         */
        suspend fun add(frame: VideoFrame): Boolean =
            recording.addVideo(frame) && !recording.isFull && ++added < PreRoll.MAX_FRAMES && frame.timestamp in span.first..<span.last

        /** Goes through even if this is cancelled: nothing else would save the clip or delete what's left of it. */
        suspend fun save() = withContext(NonCancellable) {
            if (!recording.hasContent) return@withContext recording.discard()
            try {
                attach(recording.finish(keepUnsaved = roomToKeep()).fileName)
            } catch (e: RecordingKeptException) {
                // It's saved later under this name, so the event can have it now. The disk is likely
                // still full, so clips wait a while all the same.
                attach(e.fileName)
                throw e
            }
        }

        /**
         * Removed while this was recording, the event can't delete the video: this does. A kept one
         * isn't there yet, so it's saved later all the same, as an ordinary video.
         */
        private suspend fun attach(fileName: String) {
            if (!events.attachClip(event, fileName)) media.deleteVideo(fileName)
        }
    }

    /** A clip that can't be saved is kept only within bounds: one a minute per camera for a week could fill the disk. */
    private suspend fun roomToKeep(): Boolean = catching {
        unsaved.observeSize().first() < KEPT_AT_MOST && unsaved.freeSpace() >= FREE_AT_LEAST
    }.getOrDefault(false)

    private companion object {
        val PRE_ROLL: Duration = 5.seconds
        val POST_ROLL: Duration = 15.seconds
        val RETRY: Duration = 1.minutes

        /** What everything kept may take, hand recordings included, for another clip to be kept. */
        const val KEPT_AT_MOST = 100L * 1024 * 1024

        /** What must be free where they're kept, for another clip to be kept. */
        const val FREE_AT_LEAST = 500L * 1024 * 1024
    }
}
