package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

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
    return {
        choose(FileDialog.LOAD, null)?.let { file -> callback.value(runCatching { file.readText() }.getOrNull()) }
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
