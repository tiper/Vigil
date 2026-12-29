package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.media.MediaLibrary
import io.github.tiper.vigil.data.media.Jpeg
import io.github.tiper.vigil.data.media.MOVIE
import io.github.tiper.vigil.data.media.MjpegMovWriter
import io.github.tiper.vigil.data.media.UnsavedRecordings
import io.github.tiper.vigil.data.media.UnsavedRecordings.Companion.SPACE_MARGIN
import io.github.tiper.vigil.data.media.VideoMovWriter
import io.github.tiper.vigil.data.media.append
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.RawSink
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Inject
@ContributesBinding(AppScope::class)
internal class DefaultMediaRepository(
    private val library: MediaLibrary,
    private val unsaved: UnsavedRecordings,
    @IoDispatcher private val io: CoroutineDispatcher,
) : MediaRepository {

    override val isRecordingSupported: Boolean get() = library.supportsRecording

    override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation): SavedMedia {
        val name = fileName(cameraName, "jpg")
        return SavedMedia(name, library.savePicture(name, Jpeg.withOrientation(jpeg, orientation)))
    }

    @OptIn(ExperimentalTime::class)
    override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: Instant?): Recording = withContext(io) {
        MovRecording(fileName(cameraName, "mov", at ?: Clock.System.now()), unsaved.create(), orientation)
    }

    override suspend fun playVideo(fileName: String): Boolean = withContext(io) { library.playVideo(fileName) }

    override suspend fun deleteVideo(fileName: String) = withContext(io) { library.deleteVideo(fileName) }

    /** Takes its kind of movie from what arrives first. */
    private inner class MovRecording(
        private val name: String,
        private val draft: UnsavedRecordings.Draft,
        private val orientation: PictureOrientation,
    ) : Recording {
        private val scratch = draft.samples
        private var jpegs: MjpegMovWriter? = null
        private var video: VideoMovWriter? = null
        private var written = 0

        // Saving copies the scratch file, so that much must stay free where it goes.
        override var isFull = false
            private set

        override val hasContent: Boolean get() = (jpegs?.frameCount ?: 0) > 0 || (video?.frameCount ?: 0) > 0

        override suspend fun addFrame(jpeg: ByteArray, timestamp: Duration) = withContext(io) {
            val writer = jpegs ?: MjpegMovWriter(scratch.sink(), orientation).also { jpegs = it }
            writer.addFrame(jpeg, timestamp).also { checkSpace() }
        }

        override suspend fun addVideo(frame: VideoFrame): Boolean = withContext(io) {
            val writer = video ?: VideoMovWriter(scratch.sink(), orientation).also { video = it }
            writer.addVideo(frame).also { checkSpace() }
        }

        private suspend fun checkSpace() {
            if (written++ % SPACE_CHECK_FRAMES != 0) return
            isFull = library.freeSpace() < scratch.size + SPACE_MARGIN || unsaved.freeSpace() < SPACE_MARGIN
        }

        override suspend fun addSound(chunk: AudioChunk) = withContext(io) {
            video?.addSound(chunk) ?: true
        }

        override suspend fun finish(keepUnsaved: Boolean): SavedMedia = withContext(io) {
            try {
                jpegs?.flush()
                video?.flush()
                if (keepUnsaved) return@withContext draft.save(name, ::writeHeader)
                val location = library.saveVideo(name, MOVIE) { out ->
                    writeHeader(out)
                    scratch.source().use(out::append)
                }
                SavedMedia(name, location)
            } finally {
                // Whether it was saved is what counts, not whether this can be deleted.
                runCatching { draft.discard() }
            }
        }

        private fun writeHeader(out: RawSink) {
            jpegs?.finish(out)
            video?.finish(out)
        }

        override suspend fun discard() = withContext(io) { draft.discard() }
    }

    companion object {
        private const val SPACE_CHECK_FRAMES = 64

        /**
         * "Front door 2026-11-02 08.05.09 3fa9c1.jpg" in local time, safe on every file system.
         *
         * @param unique tells it from others of the same second. A name must never be used again, as an event plays and deletes its video by it.
         */
        @OptIn(ExperimentalTime::class)
        fun fileName(
            cameraName: String,
            extension: String,
            now: Instant = Clock.System.now(),
            // Browsers without time zone data fall back to UTC.
            timeZone: TimeZone = runCatching { TimeZone.currentSystemDefault() }.getOrDefault(TimeZone.UTC),
            unique: String = Random.nextBytes(3).toHexString(),
        ): String {
            val safe = cameraName.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().ifEmpty { "Camera" }
            val t = now.toLocalDateTime(timeZone)
            fun Int.pad() = toString().padStart(2, '0')
            return "$safe ${t.year}-${t.month.number.pad()}-${t.day.pad()} ${t.hour.pad()}.${t.minute.pad()}.${t.second.pad()} $unique.$extension"
        }
    }
}
