package io.github.tiper.vigil

import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.ui.feed.pictureSize
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGContextRotateCTM
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSJSONSerialization
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetCurrentContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation

/** Opens a camera full screen, for a tapped widget. */
@Suppress("unused") // Called from Swift.
fun openCamera(id: String) {
    cameraRequests.trySend(id)
}

/**
 * Leaves in [directory], which the widgets read, the cameras' names and a new picture of each
 * camera in [shown], the ones on a widget. Behind the app lock it leaves neither: the widgets then
 * show a lock. Widgets can't reach a camera themselves, so this is all they ever show.
 */
@Suppress("unused") // Called from Swift.
@OptIn(ExperimentalForeignApi::class)
@Throws(CancellationException::class)
suspend fun updateWidgets(directory: String, shown: List<String>) = withContext(Dispatchers.Default) {
    val locked = graph.appLock.isEnabled.first()
    val cameras = if (locked) emptyList() else graph.observeCameras().first()
    val files = NSFileManager.defaultManager
    files.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
    // No list at all says the lock is on.
    val contents = if (locked) emptyMap() else mapOf("cameras" to cameras.map { mapOf("id" to it.id.value, "name" to it.name) })
    NSJSONSerialization.dataWithJSONObject(contents, 0u, null)?.writeToFile("$directory/$CAMERAS_FILE", atomically = true)

    val kept = cameras.filter { it.id.value in shown }
    val pictures = kept.map { it.id.value + PICTURE }
    files.contentsOfDirectoryAtPath(directory, null).orEmpty()
        .filter { it is String && it.endsWith(PICTURE) && it !in pictures }
        .forEach { files.removeItemAtPath("$directory/$it", null) }
    coroutineScope {
        kept.forEach { camera ->
            launch {
                graph.takeCameraPicture(camera)?.fitted(camera.orientation)?.writeToFile("$directory/${camera.id.value}$PICTURE", atomically = true)
            }
        }
    }
}

/**
 * This JPEG turned the way its camera is set to show it, and no larger than a widget gets: iOS
 * refuses to draw a widget whose pictures are too big. `null` if [pictureSize] is.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.fitted(orientation: PictureOrientation): NSData? {
    if (pictureSize(this) == null) return null
    val image = UIImage.imageWithData(usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }) ?: return null
    val (width, height) = image.size.useContents { width to height }
    if (width <= 0 || height <= 0) return null
    val scale = min(1.0, PICTURE_SIDE / max(width, height))
    val drawnWidth = width * scale
    val drawnHeight = height * scale
    val size = if (orientation.isSideways) CGSizeMake(drawnHeight, drawnWidth) else CGSizeMake(drawnWidth, drawnHeight)
    UIGraphicsBeginImageContextWithOptions(size, true, 1.0)
    try {
        val context = UIGraphicsGetCurrentContext()
        size.useContents { CGContextTranslateCTM(context, this.width / 2, this.height / 2) }
        // Read from the bottom up: the picture is turned, then mirrored.
        if (orientation.mirrored) CGContextScaleCTM(context, -1.0, 1.0)
        CGContextRotateCTM(context, orientation.rotation.degrees * PI / 180)
        image.drawInRect(CGRectMake(-drawnWidth / 2, -drawnHeight / 2, drawnWidth, drawnHeight))
        return UIGraphicsGetImageFromCurrentImageContext()?.let { UIImageJPEGRepresentation(it, 0.85) }
    } finally {
        UIGraphicsEndImageContext()
    }
}

private const val CAMERAS_FILE = "cameras.json"
private const val PICTURE = ".jpg"

/** The longer side of a kept picture, in pixels. */
private const val PICTURE_SIDE = 800.0
