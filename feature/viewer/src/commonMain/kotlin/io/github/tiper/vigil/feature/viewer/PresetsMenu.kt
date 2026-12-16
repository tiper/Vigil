package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.ptz_home
import io.github.tiper.vigil.feature.viewer.resources.ptz_set_home
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_body
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_confirm
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_title
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_name
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_save
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_save_confirm
import io.github.tiper.vigil.feature.viewer.resources.ptz_presets
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.chrome.HoldWhile
import io.github.tiper.vigil.ui.components.ConfirmDialog
import org.jetbrains.compose.resources.stringResource

/** The camera's saved positions, to turn it to one and, where the camera allows, to keep new ones. */
@Composable
internal fun PresetsMenu(
    ptz: ViewerPtz,
    canSave: Boolean,
    chrome: ChromeState,
) {
    val presets by ptz.presets.collectAsStateWithLifecycle()
    if (presets.isEmpty() && !canSave) return
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<PtzPreset?>(null) }
    chrome.HoldWhile(open || naming || deleting != null)
    Box {
        ChromeButton(Icons.Default.Star, stringResource(Res.string.ptz_presets), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            presets.forEachIndexed { index, preset ->
                DropdownMenuItem(
                    text = { Text(preset.name) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // The key that goes there too.
                            if (index < PRESET_KEYS) Text("${index + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (canSave) {
                                IconButton(
                                    onClick = {
                                        open = false
                                        deleting = preset
                                    },
                                ) {
                                    Icon(Icons.Default.Close, stringResource(Res.string.ptz_preset_delete, preset.name))
                                }
                            }
                        }
                    },
                    onClick = {
                        open = false
                        ptz.goToPreset(preset)
                    },
                )
            }
            if (canSave) {
                if (presets.isNotEmpty()) HorizontalDivider()
                // Only ONVIF can ask for home, which goes with being able to save.
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ptz_home)) },
                    leadingIcon = { Icon(Icons.Default.Home, contentDescription = null) },
                    onClick = {
                        open = false
                        ptz.goHome()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ptz_set_home)) },
                    leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                    onClick = {
                        open = false
                        ptz.setHome()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ptz_preset_save)) },
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                    onClick = {
                        open = false
                        naming = true
                    },
                )
            }
        }
    }
    if (naming) {
        NamePresetDialog(
            onSave = {
                naming = false
                ptz.savePreset(it)
            },
            onDismiss = { naming = false },
        )
    }
    deleting?.let { preset ->
        ConfirmDialog(
            title = stringResource(Res.string.ptz_preset_delete_title, preset.name),
            body = stringResource(Res.string.ptz_preset_delete_body),
            confirm = stringResource(Res.string.ptz_preset_delete_confirm),
            dismiss = stringResource(CoreRes.string.cancel),
            destructive = true,
            onConfirm = {
                deleting = null
                ptz.deletePreset(preset)
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun NamePresetDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val save = { if (name.isNotBlank()) onSave(name.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.ptz_preset_save)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(Res.string.ptz_preset_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = save, enabled = name.isNotBlank()) { Text(stringResource(Res.string.ptz_preset_save_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreRes.string.cancel)) } },
    )
}
