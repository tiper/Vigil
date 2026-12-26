package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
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
    return { fileName, text ->
        // The picker exports a copy of a file, so it's written somewhere temporary first.
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + fileName)
        @Suppress("CAST_NEVER_SUCCEEDS")
        val written = (text as NSString).writeToURL(url, atomically = true, encoding = NSUTF8StringEncoding, error = null)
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

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Boolean {
    val controller = LocalUIViewController.current
    val callback = rememberUpdatedState(onOpened)
    val delegate = remember { PickerDelegate() }
    return {
        delegate.onPicked = { urls ->
            callback.value(urls.firstOrNull()?.let { NSString.stringWithContentsOfURL(it, NSUTF8StringEncoding, null) })
        }
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeJSON, UTTypePlainText), asCopy = true)
        picker.delegate = delegate
        controller.presentViewController(picker, animated = true, completion = null)
        true
    }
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
