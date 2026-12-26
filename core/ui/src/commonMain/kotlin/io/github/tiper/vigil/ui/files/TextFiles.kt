package io.github.tiper.vigil.ui.files

import androidx.compose.runtime.Composable

/**
 * Lets the user save [text] as a file named [fileName], where they choose (the browser's
 * downloads, on the web). [onSaved] says whether it was written; `false` also when they cancel,
 * or the device has no app to choose with.
 */
@Composable
expect fun rememberSaveTextFile(onSaved: (Boolean) -> Unit): (fileName: String, text: String) -> Unit

/**
 * Lets the user pick a text file to read; [onOpened] gets its contents, or `null` if they cancel or it can't be read.
 * Calling the returned function gives `false`, without calling [onOpened], when the device has no app to pick with.
 * A cancelled pick is `null` instead, so the two can be told apart.
 */
@Composable
expect fun rememberOpenTextFile(onOpened: (String?) -> Unit): () -> Boolean
