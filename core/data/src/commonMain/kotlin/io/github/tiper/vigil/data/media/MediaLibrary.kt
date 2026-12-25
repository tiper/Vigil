package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.service.VideoSound
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.files.Path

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

    /** Where a video called [fileName] and [bytes] long is already saved, if it is. */
    fun findVideo(fileName: String, bytes: Long): MediaLocation?

    /** The file at [path], for a recording in progress. */
    fun createScratch(path: Path): Scratch = FileScratch(path)

    /** Bytes free where [saveVideo] puts videos. Android answers for Vigil's cache, normally on the same disk. */
    fun freeSpace(): Long

    /** Bytes free where [directory] is, among Vigil's own files, which can be another disk. */
    fun freeSpace(directory: String): Long = freeSpace()

    /** Does [action] unless another Vigil that's running has called this for [directory] too. */
    fun ifAlone(directory: String, action: () -> Unit) = action()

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
