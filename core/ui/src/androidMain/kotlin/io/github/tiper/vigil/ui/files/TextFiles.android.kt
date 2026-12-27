package io.github.tiper.vigil.ui.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers

@Composable
actual fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit {
    val context = LocalContext.current
    // The write can outlast a recomposition, so it calls back whichever callback is current by then.
    val callback = rememberUpdatedState(onSaved)
    val scope = rememberCoroutineScope()
    // Held while the system picker is open.
    val pending = remember { arrayOfNulls<String>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_TYPE)) { uri ->
        val text = pending[0]
        pending[0] = null
        if (uri == null || text == null) {
            callback.value(false)
        } else {
            // A cloud provider may upload the file as it's written, so the screen mustn't wait on it.
            scope.launchOn(Dispatchers.IO, { oneWriteAtATime { context.writeText(uri, text) } }) {
                callback.value(it)
            }
        }
    }
    return { fileName, text ->
        pending[0] = text
        if (!launcher.launchIfAny(fileName)) {
            pending[0] = null
            callback.value(false)
        }
    }
}

@Composable
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val callback = rememberUpdatedState(onOpened)
    val scope = rememberCoroutineScope()
    val reads = remember(scope) { LatestRead(scope, Dispatchers.IO) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // A cloud provider may fetch the file as it's read, so the screen mustn't wait on it.
            reads.start({ context.readSmallText(uri) }) { callback.value(it) }
        }
    }
    // Some file managers label .json files as plain text or nothing at all.
    return { if (!launcher.launchIfAny(arrayOf(MIME_TYPE, "text/*", "application/octet-stream"))) callback.value(null) }
}

private fun Context.writeText(uri: Uri, text: String): Boolean =
    runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.encodeToByteArray()) } }.isSuccess

private fun Context.readSmallText(uri: Uri): String? =
    runCatching { contentResolver.openInputStream(uri)!!.use { readCappedText(it::read) } }.getOrNull()

/** Opens the system's picker; `false` when the device has none. */
private fun <I> ActivityResultLauncher<I>.launchIfAny(input: I): Boolean = try {
    launch(input)
    true
} catch (_: ActivityNotFoundException) {
    false
}

private const val MIME_TYPE = "application/json"
