package io.github.tiper.vigil.data.media

import android.annotation.TargetApi
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.service.VideoSound
import java.io.File
import java.io.IOException
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.asSink
import kotlinx.io.files.Path

internal actual fun createMediaLibrary(context: PlatformContext, onVideoClosed: () -> Unit, videoSound: VideoSound): MediaLibrary = AndroidMediaLibrary(context.applicationContext)

/**
 * Pictures/Vigil and Movies/Vigil in shared storage via MediaStore, so they show up in the
 * gallery. Before Android 10 that needs a storage permission, so older versions use the
 * app's own folder in external storage instead.
 */
private class AndroidMediaLibrary(private val context: Context) : MediaLibrary {
    override val supportsRecording = true

    override val backgroundRecording = BackgroundRecording.WhenAllowed

    override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation =
        save(fileName, "image/jpeg", Environment.DIRECTORY_PICTURES, Collection.Images) { it.write(Buffer().apply { write(jpeg) }, jpeg.size.toLong()) }

    override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation =
        save(fileName, mimeType, Environment.DIRECTORY_MOVIES, Collection.Video, write)

    override fun playVideo(fileName: String): Boolean {
        val video = videoUri(fileName) ?: return false
        // Vigil's own player, so that watching what a camera saw doesn't hand it to another app.
        // By its class: before Android 10 the video is a file, which an intent that could leave Vigil may not carry.
        val player = Intent()
            .setClassName(context, VIDEO_ACTIVITY)
            .setDataAndType(video, context.contentResolver.getType(video) ?: "video/quicktime")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(player)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    override fun deleteVideo(fileName: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            ownVideo(fileName).delete()
            return
        }
        // After a reinstall the file belongs to the old install, and stays in the gallery.
        videoUri(fileName)?.let { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    override fun findVideo(fileName: String, bytes: Long): MediaLocation? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return galleryVideo(fileName, bytes)?.let { MediaLocation.Folder(GALLERY_VIDEOS) }
        val folder = ownVideos().path
        return if (hasFile(Path(folder), fileName, bytes)) MediaLocation.Folder(folder) else null
    }

    private fun videoUri(fileName: String): Uri? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) ownVideo(fileName).takeIf(File::exists)?.let(Uri::fromFile) else galleryVideo(fileName)

    /** @param bytes how long it has to be, and all there. */
    @TargetApi(Build.VERSION_CODES.Q)
    private fun galleryVideo(fileName: String, bytes: Long? = null): Uri? {
        val videos = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val named = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val query = if (bytes == null) named else "$named AND ${MediaStore.MediaColumns.SIZE} = $bytes AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val where = arrayOf(fileName, "$GALLERY_VIDEOS/")
        return context.contentResolver.query(videos, arrayOf(MediaStore.MediaColumns._ID), query, where, null)?.use {
            if (it.moveToFirst()) ContentUris.withAppendedId(videos, it.getLong(0)) else null
        }
    }

    /** Where videos go before Android 10. */
    private fun ownVideos() = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Vigil")

    private fun ownVideo(fileName: String) = File(ownVideos(), fileName)

    /**
     * Shared storage, where videos go on every version: it can be on another disk than Vigil's own files,
     * an SD card the phone has taken in as its storage, say. Vigil's cache when that storage isn't there.
     */
    override fun freeSpace(): Long = freeSpaceAt((context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.cacheDir).path)

    override fun freeSpace(directory: String): Long = freeSpaceAt(directory)

    private enum class Collection { Images, Video }

    private companion object {
        val GALLERY_VIDEOS = "${Environment.DIRECTORY_MOVIES}/Vigil"
        const val VIDEO_ACTIVITY = "io.github.tiper.vigil.android.VideoActivity"
    }

    private fun save(fileName: String, mimeType: String, directory: String, collection: Collection, write: (RawSink) -> Unit): MediaLocation {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val folder = File(context.getExternalFilesDir(directory), "Vigil").path
            writeFile(Path(folder), fileName, write)
            return MediaLocation.Folder(folder)
        }
        val resolver = context.contentResolver
        val uri: Uri = when (collection) {
            Collection.Images -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Collection.Video -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/Vigil")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val item = resolver.insert(uri, values) ?: throw IOException("MediaStore refused $fileName")
        try {
            (resolver.openOutputStream(item) ?: throw IOException("Can't write $fileName")).asSink().use(write)
            val shown = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(item, shown, null, null) == 0) throw IOException("$fileName has gone from the gallery")
        } catch (e: Throwable) {
            runCatching { resolver.delete(item, null, null) }.onFailure(e::addSuppressed)
            throw e
        }
        return MediaLocation.Folder("$directory/Vigil")
    }
}
