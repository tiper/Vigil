package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalTime::class)
interface MediaRepository {
    /** Browsers have nowhere to stream a long recording to, so the web build only takes snapshots. */
    val isRecordingSupported: Boolean

    /** Saves [jpeg], tagged so viewers turn it the way [orientation] says. */
    suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation): SavedMedia

    /**
     * Starts a recording whose players turn the picture the way [orientation] says.
     *
     * @param at when what it shows happened, for naming it; `null` for now.
     */
    suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: Instant? = null): Recording

    /** Plays a saved video in the platform's player. @return `false` if it has gone, or nothing here can play it. */
    suspend fun playVideo(fileName: String): Boolean

    /** Deletes a saved video, if it's still there. */
    suspend fun deleteVideo(fileName: String)
}

/** A recording in progress. Frames must arrive in order; [finish] or [discard] exactly once. */
interface Recording {
    /**
     * @param timestamp time since the recording started.
     * @return `false` once the recording can't go on: the movie can hold no more.
     */
    suspend fun addFrame(jpeg: ByteArray, timestamp: Duration): Boolean

    /**
     * Keeps video as the camera encoded it, starting at the first keyframe.
     *
     * @return `false` once the recording can't go on: the camera changed resolution or
     * codec, or the movie can hold no more.
     */
    suspend fun addVideo(frame: VideoFrame): Boolean

    /**
     * The camera's sound, for a recording of its video.
     *
     * @return `false` once the recording can't go on: the movie can hold no more.
     */
    suspend fun addSound(chunk: AudioChunk): Boolean

    /** Whether anything has gone into the file yet. */
    val hasContent: Boolean

    /** Whether to stop here: much more and there'd be no room left to save what's been recorded. */
    val isFull: Boolean

    /**
     * Saves it among the user's videos.
     *
     * @param keepUnsaved whether to keep it if that fails, for [UnsavedRecordingRepository.retry]; it's deleted otherwise.
     * @throws RecordingKeptException if it failed and was kept.
     */
    suspend fun finish(keepUnsaved: Boolean = false): SavedMedia

    suspend fun discard()
}

/** A recording couldn't be saved, but wasn't lost: it's saved as [fileName] once it can be. */
class RecordingKeptException(val fileName: String, cause: Throwable) : Exception(cause)

/** Recordings that couldn't be saved among the user's videos, kept on the device for a week so it can be tried again. */
interface UnsavedRecordingRepository {
    /** How many bytes they take. */
    fun observeSize(): Flow<Long>

    /** How many bytes they take on the disk, with those kept by another Vigil that's running, which [observeSize] leaves out. */
    suspend fun sizeOnDisk(): Long = observeSize().first()

    /** How many bytes are free on the disk they're kept on. */
    suspend fun freeSpace(): Long

    /** Tries to save each again, and deletes any over a week old that still can't be. */
    suspend fun retry(): Retried

    suspend fun deleteAll()

    /** What came of it: those [saved], and how many are still [kept] and how many were [lost]. */
    class Retried(val saved: List<SavedMedia> = emptyList(), val kept: Int = 0, val lost: Int = 0)
}
