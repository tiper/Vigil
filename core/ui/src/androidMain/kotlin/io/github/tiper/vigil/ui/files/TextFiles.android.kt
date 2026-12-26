package io.github.tiper.vigil.ui.files

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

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
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onOpened(runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull())
        }
    }
    // Some file managers label .json files as plain text or nothing at all.
    return { if (!launcher.launchIfAny(arrayOf(MIME_TYPE, "text/*", "application/octet-stream"))) onOpened(null) }
}

/** Opens the system's picker; `false` when the device has none. */
private fun <I> ActivityResultLauncher<I>.launchIfAny(input: I): Boolean = try {
    launch(input)
    true
} catch (_: ActivityNotFoundException) {
    false
}

private const val MIME_TYPE = "application/json"
