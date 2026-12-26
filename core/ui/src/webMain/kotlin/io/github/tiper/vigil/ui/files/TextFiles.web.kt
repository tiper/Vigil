package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState

@Composable
actual fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit {
    val callback = rememberUpdatedState(onSaved)
    return { fileName, text ->
        download(fileName, text)
        // The browser takes it from here; it doesn't say where, or whether, it was kept.
        callback.value(true)
    }
}

@Composable
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Boolean {
    val callback = rememberUpdatedState(onOpened)
    return {
        pickText { text -> callback.value(text) }
        true
    }
}

private fun download(fileName: String, text: String): Unit = js(
    """{
    const url = URL.createObjectURL(new Blob([text], { type: 'application/json' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10000);
    }""",
)

/** Browsers don't report a cancelled file chooser, so [onText] is only called when a file was picked. */
private fun pickText(onText: (String?) -> Unit): Unit = js(
    """{
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.json,application/json,text/plain';
    input.onchange = () => {
        const file = input.files && input.files[0];
        if (!file) return;
        file.text().then((text) => onText(text), () => onText(null));
    };
    input.click();
    }""",
)
