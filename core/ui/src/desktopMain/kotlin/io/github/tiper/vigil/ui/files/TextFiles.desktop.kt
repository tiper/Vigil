package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
actual fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit {
    val callback = rememberUpdatedState(onSaved)
    return { fileName, text ->
        val file = choose(FileDialog.SAVE, fileName)
        callback.value(file != null && runCatching { file.writeText(text) }.isSuccess)
    }
}

@Composable
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onOpened)
    val scope = rememberCoroutineScope()
    return {
        choose(FileDialog.LOAD, null)?.let { file ->
            // A network drive can be slow to read, and the window mustn't wait on it.
            scope.launch {
                val text = withContext(Dispatchers.IO) { runCatching { file.inputStream().use { readCappedText(it::read) } }.getOrNull() }
                callback.value(text)
            }
        }
    }
}

/** The system's own file dialog; it blocks until the user is done. */
private fun choose(mode: Int, fileName: String?): File? {
    val dialog = FileDialog(null as Frame?, null, mode).apply {
        file = fileName ?: "*.json"
        isVisible = true
    }
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}
