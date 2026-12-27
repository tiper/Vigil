package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
actual fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onOpened)
    // Only the latest pick counts, should an earlier file take longer to read.
    val latest = remember { intArrayOf(0) }
    return {
        var pick = 0
        pickText(MAX_TEXT_FILE_BYTES, onChosen = { pick = ++latest[0] }) { text -> if (pick == latest[0]) callback.value(text) }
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

/**
 * [onChosen], then [onText], are only called when a file was picked: cancelling doesn't fire `change`.
 * [onText] gets `null` for one over [maxBytes].
 */
private fun pickText(maxBytes: Int, onChosen: () -> Unit, onText: (String?) -> Unit): Unit = js(
    """{
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.json,application/json,text/plain';
    input.onchange = () => {
        const file = input.files && input.files[0];
        if (!file) return;
        onChosen();
        if (file.size > maxBytes) { onText(null); return; }
        file.text().then((text) => onText(text), () => onText(null));
    };
    input.click();
    }""",
)
