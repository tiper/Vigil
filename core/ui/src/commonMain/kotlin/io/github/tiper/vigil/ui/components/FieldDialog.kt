package io.github.tiper.vigil.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.ui.window.LARGE_TEXT
import io.github.tiper.vigil.ui.window.windowIsShort
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

/**
 * A question answered by typing. Material's own dialog holds on to its title and buttons and takes
 * the room from what's between them, which on a phone on its side, with the keyboard up, is all of it.
 *
 * @param content the field, which is to take the focus requester it's given, and what goes with it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    content: @Composable ColumnScope.(focus: FocusRequester) -> Unit,
) {
    val short = windowIsShort()
    BasicAlertDialog(onDismiss) {
        val focus = remember { FocusRequester() }
        val window = LocalWindowInfo.current
        LaunchedEffect(Unit) {
            // Asked any sooner, the dialog isn't there yet to take it.
            snapshotFlow { window.isWindowFocused }.first { it }
            runCatching { focus.requestFocus() }
        }
        Surface(shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor, tonalElevation = AlertDialogDefaults.TonalElevation) {
            Column(
                verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 16.dp),
                modifier = Modifier.semantics { paneTitle = title }.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = if (short) 12.dp else 24.dp),
            ) {
                val heading = @Composable { modifier: Modifier ->
                    Text(
                        title,
                        style = if (short) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                        color = AlertDialogDefaults.titleContentColor,
                        modifier = modifier.semantics { heading() },
                    )
                }
                val buttons = @Composable {
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
                    confirm()
                }
                if (short) {
                    // Above the field, as the keyboard covers what's below it.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        // Large text leaves room for the buttons or the title, and the button says what it does.
                        if (LocalDensity.current.fontScale < LARGE_TEXT) heading(Modifier.weight(1f))
                        buttons()
                    }
                } else {
                    heading(Modifier)
                }
                // Called from one place, so that turning the phone keeps the field, with its focus and where the typing was.
                content(focus)
                if (!short) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) { buttons() }
                }
            }
        }
    }
}
