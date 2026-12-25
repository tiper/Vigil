package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.service.VideoSound
import java.awt.Desktop
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.files.Path

internal actual fun createMediaLibrary(context: PlatformContext, onVideoClosed: () -> Unit, videoSound: VideoSound): MediaLibrary = DesktopMediaLibrary()

/** ~/Pictures/Vigil and ~/Movies/Vigil (~/Videos/Vigil outside macOS). */
private class DesktopMediaLibrary : MediaLibrary {
    private val home = System.getProperty("user.home")
    private val isMac = System.getProperty("os.name").orEmpty().startsWith("Mac")
    private val pictures = Path(home, "Pictures", "Vigil")
    private val videos = Path(home, if (isMac) "Movies" else "Videos", "Vigil")

    override val supportsRecording = true

    override val backgroundRecording = BackgroundRecording.WhileRunning

    override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation {
        writeFile(pictures, fileName) { sink -> sink.write(Buffer().apply { write(jpeg) }, jpeg.size.toLong()) }
        return MediaLocation.Folder(pictures.toString())
    }

    override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation {
        writeFile(videos, fileName, write)
        return MediaLocation.Folder(videos.toString())
    }

    override fun playVideo(fileName: String): Boolean {
        val video = File(videos.toString(), fileName)
        return video.exists() && runCatching { Desktop.getDesktop().open(video) }.isSuccess
    }

    override fun deleteVideo(fileName: String) {
        File(videos.toString(), fileName).delete()
    }

    override fun findVideo(fileName: String, bytes: Long): MediaLocation? =
        if (hasFile(videos, fileName, bytes)) MediaLocation.Folder(videos.toString()) else null

    override fun freeSpace(): Long = freeSpace(videos.toString())

    /** Asks the nearest folder there is: a missing one, or a link to a disk that's gone, would have no space at all. */
    override fun freeSpace(directory: String): Long =
        generateSequence(File(directory).absoluteFile, File::getParentFile).firstOrNull(File::exists)?.usableSpace ?: 0

    /** Held until this Vigil ends, however it does: the system lets go of it. */
    private var using: FileLock? = null

    override fun ifAlone(directory: String, action: () -> Unit) {
        val file = FileChannel.open(File("$directory.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)
        // The first byte lets one Vigil in here at a time. The rest is shared by all that are running, so only one that's alone can have it to itself.
        file.lock(0, 1, false).use {
            try {
                file.tryLock(1, Long.MAX_VALUE - 1, false)?.use { action() }
            } finally {
                // Even if that failed, as this Vigil goes on to record.
                using = file.lock(1, Long.MAX_VALUE - 1, true)
            }
        }
    }
}
