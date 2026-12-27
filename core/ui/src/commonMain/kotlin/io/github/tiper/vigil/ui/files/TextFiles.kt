package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable

/**
 * Lets the user save [text] as a file named [fileName], where they choose (the browser's
 * downloads, on the web). [onSaved] says whether it was written; `false` also when they cancel,
 * or the device has no app to choose with. [onSaved] runs on the main thread; any file write
 * happens off it.
 */
@Composable
expect fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit

/**
 * Lets the user pick a text file to read; [onOpened] gets its contents, or `null` if it can't be read,
 * is over [MAX_TEXT_FILE_BYTES], or the device has no app to pick with. Cancelling doesn't call it.
 * [onOpened] runs on the main thread, but the file is read off it. Picking again before a read is done
 * drops the earlier pick.
 */
@Composable
expect fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Unit
