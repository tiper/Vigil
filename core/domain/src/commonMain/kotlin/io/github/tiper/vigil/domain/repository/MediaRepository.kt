package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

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

    suspend fun finish(): SavedMedia

    suspend fun discard()
}
