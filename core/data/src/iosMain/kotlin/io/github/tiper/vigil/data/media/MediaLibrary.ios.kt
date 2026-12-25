package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.service.VideoSound
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.io.RawSink
import kotlinx.io.files.Path
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVKit.AVPlayerViewController
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

internal actual fun createMediaLibrary(context: PlatformContext, onVideoClosed: () -> Unit, videoSound: VideoSound): MediaLibrary = IosMediaLibrary(onVideoClosed, videoSound)

/**
 * Snapshots go to Photos. Recordings go to the app's Documents folder, which the Files app shows
 * under "Vigil".
 */
private class IosMediaLibrary(private val onVideoClosed: () -> Unit, private val videoSound: VideoSound) : MediaLibrary {
    override val supportsRecording = true

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation {
        val data = jpeg.usePinned { NSData.create(bytes = it.addressOf(0), length = jpeg.size.toULong()) }
        suspendCancellableCoroutine { continuation ->
            PHPhotoLibrary.sharedPhotoLibrary().performChanges(
                changeBlock = {
                    PHAssetCreationRequest.creationRequestForAsset().addResourceWithType(PHAssetResourceTypePhoto, data, null)
                },
                completionHandler = { success, error ->
                    if (success) continuation.resume(Unit)
                    else continuation.resumeWithException(IllegalStateException(error?.localizedDescription ?: "Couldn't save to Photos"))
                },
            )
        }
        return MediaLocation.PhotoLibrary
    }

    override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation {
        writeFile(Path(documents(), RECORDINGS), fileName, write)
        return MediaLocation.AppFiles(RECORDINGS)
    }

    override fun findVideo(fileName: String, bytes: Long): MediaLocation? =
        if (hasFile(Path(documents(), RECORDINGS), fileName, bytes)) MediaLocation.AppFiles(RECORDINGS) else null

    @OptIn(ExperimentalForeignApi::class)
    override fun playVideo(fileName: String): Boolean {
        val path = Path(documents(), RECORDINGS, fileName).toString()
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return false
        dispatch_async(dispatch_get_main_queue()) {
            var top = UIApplication.sharedApplication.keyWindow?.rootViewController
            while (top?.presentedViewController != null) top = top?.presentedViewController
            val player = VideoPlayer(onVideoClosed, videoSound).apply { setPlayer(AVPlayer(uRL = NSURL.fileURLWithPath(path))) }
            top?.presentViewController(player, animated = true) { player.player?.play() }
        }
        return true
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun deleteVideo(fileName: String) {
        NSFileManager.defaultManager.removeItemAtPath(Path(documents(), RECORDINGS, fileName).toString(), null)
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun freeSpace(): Long {
        val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(NSTemporaryDirectory(), null)
        return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: Long.MAX_VALUE
    }

    /** Footage and unsaved recordings are in Application Support, which iCloud and computer backups would otherwise take. */
    @OptIn(ExperimentalForeignApi::class)
    override fun keepOutOfBackups(directory: String) {
        NSURL.fileURLWithPath(directory, isDirectory = true).setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
    }

    private companion object {
        const val RECORDINGS = "Recordings"
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun documents(): String =
        NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)!!.path!!
}

/** Plays one video, until it's closed or Vigil is left: coming back goes through the app lock, which can't cover this. */
internal class VideoPlayer(private val onClosed: () -> Unit, private val sound: VideoSound) : AVPlayerViewController(nibName = null, bundle = null) {
    private var leaving: NSObjectProtocol? = null
    private var hasSound = false

    /** Before Vigil's own screen has gone, which is when the cameras' sound stops. */
    override fun viewWillAppear(animated: Boolean) {
        super.viewWillAppear(animated)
        if (hasSound) return // A swipe to close it was let go.
        hasSound = true
        sound.begin()
    }

    override fun viewDidAppear(animated: Boolean) {
        super.viewDidAppear(animated)
        if (leaving != null) return
        leaving = NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
            dismissViewControllerAnimated(false, completion = null)
        }
    }

    override fun viewWillDisappear(animated: Boolean) {
        super.viewWillDisappear(animated)
        // Before Vigil's own screen appears again, which is when the lock decides.
        onClosed()
    }

    override fun viewDidDisappear(animated: Boolean) {
        super.viewDidDisappear(animated)
        leaving?.let(NSNotificationCenter.defaultCenter::removeObserver)
        leaving = null
        player?.pause()
        hasSound = false
        sound.end()
    }
}
