package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.ptz_home
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_body
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_confirm
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_title
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_name
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_save
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_save_confirm
import io.github.tiper.vigil.feature.viewer.resources.ptz_presets
import io.github.tiper.vigil.feature.viewer.resources.ptz_set_home
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.chrome.HoldWhile
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.FieldDialog
import io.github.tiper.vigil.ui.components.MenuItem
import io.github.tiper.vigil.ui.components.OptionsMenu
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput
import org.jetbrains.compose.resources.stringResource

/**
 * What's being asked about the saved positions. Kept apart from the menu it came from, which goes
 * with the rest of its layout when the phone is turned, and a half-typed name with it.
 */
@Stable
internal class PresetQuestions {
    var naming by mutableStateOf(false)
    var name by mutableStateOf("")
    var deleting by mutableStateOf<PtzPreset?>(null)
}

/** Starts afresh when [camera] gets another address or sign-in, as what was being asked was about the one before. */
@Composable
internal fun rememberPresetQuestions(camera: Camera?): PresetQuestions =
    remember(camera?.onvif, camera?.webPtz, camera?.credentials) { PresetQuestions() }

/** The camera's saved positions, to turn it to one and, where the camera allows, to keep new ones. */
@Composable
internal fun PresetsMenu(
    ptz: ViewerPtz,
    canSave: Boolean,
    chrome: ChromeState,
    questions: PresetQuestions,
    button: @Composable (onClick: () -> Unit) -> Unit = { ChromeButton(Icons.Default.LocationOn, stringResource(Res.string.ptz_presets), onClick = it) },
) {
    val presets by ptz.presets.collectAsStateWithLifecycle()
    if (presets.isEmpty() && !canSave) return
    // Closes when the questions start afresh, as what's in it acts on the camera shown.
    var open by remember(questions) { mutableStateOf(false) }
    chrome.HoldWhile(open)
    Box {
        button { open = true }
        OptionsMenu(expanded = open, atTheEdge = true, onDismiss = { open = false }) {
            presets.forEachIndexed { index, preset ->
                DropdownMenuItem(
                    text = { Text(preset.name) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // The key that goes there too.
                            if (index < PRESET_KEYS && lastInput == LastInput.Keys) Text("${index + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (canSave) {
                                IconButton(
                                    onClick = { choose { questions.deleting = preset } },
                                ) {
                                    Icon(Icons.Default.Close, stringResource(Res.string.ptz_preset_delete, preset.name))
                                }
                            }
                        }
                    },
                    onClick = { choose { ptz.goToPreset(preset) } },
                )
            }
            if (canSave) {
                if (presets.isNotEmpty()) HorizontalDivider()
                // Only ONVIF can ask for home, which goes with being able to save.
                MenuItem(stringResource(Res.string.ptz_home), Icons.Default.Home, onClick = ptz::goHome)
                MenuItem(stringResource(Res.string.ptz_set_home), Icons.Default.LocationOn, onClick = ptz::setHome)
                MenuItem(
                    stringResource(Res.string.ptz_preset_save),
                    Icons.Default.Add,
                    onClick = {
                        questions.name = ""
                        questions.naming = true
                    },
                )
            }
        }
    }
}

/** Asks what [PresetsMenu] needs to know. */
@Composable
internal fun PresetDialogs(ptz: ViewerPtz, questions: PresetQuestions, chrome: ChromeState) {
    chrome.HoldWhile(questions.naming || questions.deleting != null)
    if (questions.naming) {
        NamePresetDialog(
            questions,
            onSave = {
                questions.naming = false
                ptz.savePreset(it)
            },
            onDismiss = { questions.naming = false },
        )
    }
    questions.deleting?.let { preset ->
        ConfirmDialog(
            title = stringResource(Res.string.ptz_preset_delete_title, preset.name),
            body = stringResource(Res.string.ptz_preset_delete_body),
            confirm = stringResource(Res.string.ptz_preset_delete_confirm),
            dismiss = stringResource(CoreRes.string.cancel),
            destructive = true,
            onConfirm = {
                questions.deleting = null
                ptz.deletePreset(preset)
            },
            onDismiss = { questions.deleting = null },
        )
    }
}

@Composable
private fun NamePresetDialog(questions: PresetQuestions, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val name = questions.name
    val save = { if (name.isNotBlank()) onSave(name.trim()) }
    FieldDialog(
        title = stringResource(Res.string.ptz_preset_save),
        onDismiss = onDismiss,
        confirm = { TextButton(onClick = save, enabled = name.isNotBlank()) { Text(stringResource(Res.string.ptz_preset_save_confirm)) } },
    ) { focus ->
        OutlinedTextField(
            value = name,
            onValueChange = { questions.name = it },
            label = { Text(stringResource(Res.string.ptz_preset_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}
