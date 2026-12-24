package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.service.VideoSound
import kotlin.io.encoding.Base64
import kotlinx.browser.document
import kotlinx.io.RawSink
import org.w3c.dom.HTMLAnchorElement

internal actual fun createMediaLibrary(context: PlatformContext, onVideoClosed: () -> Unit, videoSound: VideoSound): MediaLibrary = BrowserMediaLibrary

/** Snapshots become downloads. There's no file system to stream a recording into. */
private object BrowserMediaLibrary : MediaLibrary {
    override val supportsRecording = false

    override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation {
        val link = document.createElement("a").unsafeCast<HTMLAnchorElement>()
        link.href = "data:image/jpeg;base64," + Base64.encode(jpeg)
        link.download = fileName
        link.click()
        return MediaLocation.Downloads
    }

    override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation =
        throw UnsupportedOperationException("Recording isn't available in the browser")

    override fun playVideo(fileName: String): Boolean = false

    override fun deleteVideo(fileName: String) = Unit

    override fun createScratch(): Scratch = throw UnsupportedOperationException("Recording isn't available in the browser")

    override fun freeSpace(): Long = Long.MAX_VALUE
}
