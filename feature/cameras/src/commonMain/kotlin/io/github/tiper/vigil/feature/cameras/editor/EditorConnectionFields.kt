package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.ValidationError
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.error_name_blank
import io.github.tiper.vigil.feature.cameras.resources.error_preview_url_invalid
import io.github.tiper.vigil.feature.cameras.resources.error_url_invalid
import io.github.tiper.vigil.feature.cameras.resources.error_url_scheme
import io.github.tiper.vigil.feature.cameras.resources.field_group
import io.github.tiper.vigil.feature.cameras.resources.field_group_hint
import io.github.tiper.vigil.feature.cameras.resources.field_name
import io.github.tiper.vigil.feature.cameras.resources.field_password
import io.github.tiper.vigil.feature.cameras.resources.field_preview_url
import io.github.tiper.vigil.feature.cameras.resources.field_preview_url_body
import io.github.tiper.vigil.feature.cameras.resources.field_refresh_seconds
import io.github.tiper.vigil.feature.cameras.resources.field_url
import io.github.tiper.vigil.feature.cameras.resources.field_username
import io.github.tiper.vigil.feature.cameras.resources.hide_password
import io.github.tiper.vigil.feature.cameras.resources.show_password
import io.github.tiper.vigil.feature.cameras.resources.simple_address
import io.github.tiper.vigil.ui.icons.VigilIcons
import org.jetbrains.compose.resources.stringResource

/** What the camera is called, and the group it shows in. */
@Composable
internal fun IdentityFields(form: CameraForm, errors: Set<ValidationError>, onChange: FormChange) {
    OutlinedTextField(
        value = form.name,
        onValueChange = { name -> onChange { it.copy(name = name) } },
        label = { Text(stringResource(Res.string.field_name)) },
        isError = ValidationError.BlankName in errors,
        supportingText = errorText(errors, ValidationError.BlankName to stringResource(Res.string.error_name_blank)),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = form.group,
        onValueChange = { group -> onChange { it.copy(group = group) } },
        label = { Text(stringResource(Res.string.field_group)) },
        placeholder = { Text(stringResource(Res.string.field_group_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** How to reach the camera: its stream's address, or the camera's own to find one from, and its sign-in. */
@Composable
internal fun ConnectionFields(state: CameraEditorUiState, viewModel: CameraEditorViewModel) {
    val form = state.form
    val onChange: FormChange = viewModel::updateForm
    val focusManager = LocalFocusManager.current
    if (state.isAdvanced) {
        SegmentedChoice(Protocol.entries, form.protocol, { protocol -> onChange { it.copy(protocol = protocol) } }) { Text(it.label) }
        OutlinedTextField(
            value = form.url,
            onValueChange = { url -> onChange { it.copy(url = url) } },
            label = { Text(stringResource(Res.string.field_url)) },
            placeholder = { Text(form.protocol.urlHint) },
            isError = streamFieldError(state, StreamRole.FullScreen) != null,
            supportingText = streamFieldError(state, StreamRole.FullScreen)?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        if (form.protocol != Protocol.Snapshot) {
            OutlinedTextField(
                value = form.previewUrl,
                onValueChange = { url -> onChange { it.copy(previewUrl = url) } },
                label = { Text(stringResource(Res.string.field_preview_url)) },
                placeholder = { Text(form.protocol.urlHint) },
                isError = streamFieldError(state, StreamRole.Grids) != null,
                supportingText = { Text(streamFieldError(state, StreamRole.Grids) ?: stringResource(Res.string.field_preview_url_body)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (form.protocol == Protocol.Snapshot) {
            OutlinedTextField(
                value = form.refreshSeconds,
                onValueChange = { value -> onChange { it.copy(refreshSeconds = value.filter(Char::isDigit)) } },
                label = { Text(stringResource(Res.string.field_refresh_seconds)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        AddressFields(form, onChange)
    }
    OutlinedTextField(
        value = form.username,
        onValueChange = { username -> onChange { it.copy(username = username) } },
        label = { Text(stringResource(Res.string.field_username)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    var showPassword by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = form.password,
        onValueChange = { password -> onChange { it.copy(password = password) } },
        label = { Text(stringResource(Res.string.field_password)) },
        singleLine = true,
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
                Icon(
                    if (showPassword) VigilIcons.VisibilityOff else VigilIcons.Visibility,
                    contentDescription = stringResource(if (showPassword) Res.string.hide_password else Res.string.show_password),
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                focusManager.clearFocus()
                if (!state.isAdvanced) viewModel.detect()
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    if (!state.isAdvanced) {
        StreamFinder(state, viewModel)
    } else if (state.isNew) {
        TextButton(onClick = { viewModel.setAdvanced(false) }) { Text(stringResource(Res.string.simple_address)) }
    }
}

/**
 * What's wrong with a stream's field, in red under it: the address it was given doesn't do, or
 * detection couldn't find the stream and the field is still empty. `null` for nothing.
 */
@Composable
internal fun streamFieldError(state: CameraEditorUiState, role: StreamRole): String? {
    val invalid = when (role) {
        StreamRole.FullScreen -> when {
            ValidationError.InvalidUrl in state.errors -> stringResource(Res.string.error_url_invalid)
            ValidationError.UrlSchemeMismatch in state.errors -> stringResource(Res.string.error_url_scheme, state.form.protocol.label)
            else -> null
        }
        StreamRole.Grids -> stringResource(Res.string.error_preview_url_invalid).takeIf { ValidationError.InvalidPreviewUrl in state.errors }
    }
    return invalid ?: stringResource(role.unfoundWarning).takeIf { state.isMissing(role) }
}

private fun errorText(
    errors: Set<ValidationError>,
    vararg messages: Pair<ValidationError, String>,
): (@Composable () -> Unit)? {
    val message = messages.firstOrNull { it.first in errors }?.second ?: return null
    return { Text(message) }
}
