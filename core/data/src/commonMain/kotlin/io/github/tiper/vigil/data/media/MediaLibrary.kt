package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.service.VideoSound
import kotlinx.io.RawSink
import kotlinx.io.RawSource

/** Where snapshots and recordings end up: the platform's photo and video locations. */
internal interface MediaLibrary {
    val supportsRecording: Boolean

    suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation

    /** Writes a video by calling [write] with a sink for the final file. */
    suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation

    /** Opens a saved video in the platform's player. @return whether it did. */
    fun playVideo(fileName: String): Boolean

    /** Deletes a saved video, if it's still there and still this app's to delete. */
    fun deleteVideo(fileName: String)

    /** Temporary storage for a recording in progress. */
    fun createScratch(): Scratch

    /** Bytes free where recordings are kept. */
    fun freeSpace(): Long

    /** Bytes free where a recording in progress is, which can be another disk. */
    fun scratchSpace(): Long = freeSpace()

    /** When cameras can go on being recorded by themselves. */
    val backgroundRecording: BackgroundRecording get() = BackgroundRecording.Never

    /** Makes sure nothing in [directory] ends up in a backup of the device, where the system makes them. */
    fun keepOutOfBackups(directory: String) = Unit
}

internal interface Scratch {
    fun sink(): RawSink

    fun source(): RawSource

    val size: Long

    fun delete()
}

/**
 * @param onVideoClosed called when a video that played over Vigil, where it plays in the same window, has gone.
 * @param videoSound told while that video plays.
 */
internal expect fun createMediaLibrary(context: PlatformContext, onVideoClosed: () -> Unit, videoSound: VideoSound): MediaLibrary
