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
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
actual fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit {
    val context = LocalContext.current
    // Held while the system picker is open.
    val pending = remember { arrayOfNulls<String>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_TYPE)) { uri ->
        val text = pending[0]
        pending[0] = null
        onSaved(
            uri != null && text != null && runCatching {
                context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.encodeToByteArray()) }
            }.isSuccess,
        )
    }
    return { fileName, text ->
        pending[0] = text
        if (!launcher.launchIfAny(fileName)) {
            pending[0] = null
            onSaved(false)
        }
    }
}

@Composable
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // A cloud provider may fetch the file as it's read, so the screen mustn't wait on it.
            scope.launch { onOpened(withContext(Dispatchers.IO) { context.readSmallText(uri) }) }
        }
    }
    // Some file managers label .json files as plain text or nothing at all.
    return { if (!launcher.launchIfAny(arrayOf(MIME_TYPE, "text/*", "application/octet-stream"))) onOpened(null) }
}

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
