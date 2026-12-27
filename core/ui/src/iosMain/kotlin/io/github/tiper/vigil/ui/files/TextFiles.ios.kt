package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfURL
import platform.Foundation.writeToURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
@Composable
actual fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit {
    val controller = LocalUIViewController.current
    val callback = rememberUpdatedState(onSaved)
    val delegate = remember { PickerDelegate() }
    val scope = rememberCoroutineScope()
    return { fileName, text ->
        // The picker exports a copy of a file, so it's written somewhere temporary first, off the main thread.
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + fileName)
        scope.launchOn(Dispatchers.IO, { oneWriteAtATime { url.writeText(text) } }) { written ->
            if (!written) {
                callback.value(false)
            } else {
                delegate.onPicked = { urls -> callback.value(urls.isNotEmpty()) }
                val picker = UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true)
                picker.delegate = delegate
                controller.presentViewController(picker, animated = true, completion = null)
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Unit {
    val controller = LocalUIViewController.current
    val callback = rememberUpdatedState(onOpened)
    val delegate = remember { PickerDelegate() }
    val scope = rememberCoroutineScope()
    val reads = remember(scope) { LatestRead(scope, Dispatchers.IO) }
    return {
        delegate.onPicked = { urls ->
            urls.firstOrNull()?.let { url -> reads.start({ readSmallText(url) }) { callback.value(it) } }
        }
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeJSON, UTTypePlainText), asCopy = true)
        picker.delegate = delegate
        controller.presentViewController(picker, animated = true, completion = null)
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun NSURL.writeText(text: String): Boolean {
    @Suppress("CAST_NEVER_SUCCEEDS")
    return (text as NSString).writeToURL(this, atomically = true, encoding = NSUTF8StringEncoding, error = null)
}

/** The picker hands over a copy of its own, so its size holds until it's read. */
@OptIn(ExperimentalForeignApi::class)
private fun readSmallText(url: NSURL): String? {
    val size = NSFileManager.defaultManager.attributesOfItemAtPath(url.path ?: return null, null)?.get(NSFileSize) as? NSNumber
    if (size == null || size.unsignedLongLongValue > MAX_TEXT_FILE_BYTES.toULong()) return null
    return NSString.stringWithContentsOfURL(url, NSUTF8StringEncoding, null)
}

/** The picker only holds its delegate weakly, so the composition keeps this one. */
private class PickerDelegate : NSObject(), UIDocumentPickerDelegateProtocol {
    var onPicked: (List<NSURL>) -> Unit = {}

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        onPicked(didPickDocumentsAtURLs.filterIsInstance<NSURL>())
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        onPicked(emptyList())
    }
}
