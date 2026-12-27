package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.byChannel
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.add_all_channels
import io.github.tiper.vigil.feature.cameras.resources.add_all_channels_body
import io.github.tiper.vigil.feature.cameras.resources.advanced_address
import io.github.tiper.vigil.feature.cameras.resources.brand_other
import io.github.tiper.vigil.feature.cameras.resources.channel_number
import io.github.tiper.vigil.feature.cameras.resources.detect_needs_credentials
import io.github.tiper.vigil.feature.cameras.resources.detect_not_found
import io.github.tiper.vigil.feature.cameras.resources.detect_other_network
import io.github.tiper.vigil.feature.cameras.resources.detect_refused
import io.github.tiper.vigil.feature.cameras.resources.detect_unknown_host
import io.github.tiper.vigil.feature.cameras.resources.detect_untrusted
import io.github.tiper.vigil.feature.cameras.resources.detect_unreachable
import io.github.tiper.vigil.feature.cameras.resources.detect_unsupported
import io.github.tiper.vigil.feature.cameras.resources.detect_wrong_credentials
import io.github.tiper.vigil.feature.cameras.resources.field_address
import io.github.tiper.vigil.feature.cameras.resources.field_address_hint
import io.github.tiper.vigil.feature.cameras.resources.field_port
import io.github.tiper.vigil.feature.cameras.resources.field_port_hint
import io.github.tiper.vigil.feature.cameras.resources.field_preview_url
import io.github.tiper.vigil.feature.cameras.resources.field_url
import io.github.tiper.vigil.feature.cameras.resources.find_streams
import io.github.tiper.vigil.feature.cameras.resources.finding_streams
import io.github.tiper.vigil.feature.cameras.resources.grid_stream_unfound
import io.github.tiper.vigil.feature.cameras.resources.pick_brand
import io.github.tiper.vigil.feature.cameras.resources.preview_in_grids
import io.github.tiper.vigil.feature.cameras.resources.search_brand
import io.github.tiper.vigil.feature.cameras.resources.stop_finding
import io.github.tiper.vigil.feature.cameras.resources.stream_main
import io.github.tiper.vigil.feature.cameras.resources.stream_other
import io.github.tiper.vigil.feature.cameras.resources.stream_sub
import io.github.tiper.vigil.feature.cameras.resources.stream_sub_body
import io.github.tiper.vigil.feature.cameras.resources.stream_unfound
import io.github.tiper.vigil.feature.cameras.resources.streams_found
import io.github.tiper.vigil.feature.cameras.resources.trial_no_picture
import io.github.tiper.vigil.feature.cameras.resources.trial_not_decoded
import io.github.tiper.vigil.feature.cameras.resources.trial_not_found
import io.github.tiper.vigil.feature.cameras.resources.trial_refused
import io.github.tiper.vigil.feature.cameras.resources.trial_unreachable
import io.github.tiper.vigil.feature.cameras.resources.trial_unsteady
import io.github.tiper.vigil.feature.cameras.resources.trial_unsupported
import io.github.tiper.vigil.feature.cameras.resources.trying_stream
import io.github.tiper.vigil.feature.cameras.resources.use_another_address
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.ProblemText
import io.github.tiper.vigil.ui.feed.hint
import io.github.tiper.vigil.ui.feed.summary
import io.github.tiper.vigil.ui.feed.title
import org.jetbrains.compose.resources.stringResource

/** The camera's IP address and, if it isn't a usual one, its port. */
@Composable
internal fun AddressFields(form: CameraForm, onChange: FormChange) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.address,
            onValueChange = { address -> onChange { it.copy(address = address.trim()) } },
            label = { Text(stringResource(Res.string.field_address)) },
            placeholder = { Text(stringResource(Res.string.field_address_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = form.port,
            onValueChange = { port -> onChange { it.copy(port = port.filter(Char::isDigit).take(5)) } },
            label = { Text(stringResource(Res.string.field_port)) },
            placeholder = { Text(stringResource(Res.string.field_port_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.width(112.dp),
        )
    }
}

/** Finds the camera's streams from its address and sign-in, and lets the user pick one. */
@Composable
internal fun StreamFinder(state: CameraEditorUiState, viewModel: CameraEditorViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        MainButton(onClick = viewModel::detect, enabled = state.form.address.isNotBlank() && !state.isDetecting) {
            Text(stringResource(Res.string.find_streams))
        }
        if (state.isDetecting) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Text(
                state.trying?.let { stringResource(Res.string.trying_stream, it.number, it.of) } ?: stringResource(Res.string.finding_streams),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = viewModel::stopDetecting) { Text(stringResource(Res.string.stop_finding)) }
        }
    }
    when (val detection = state.detection) {
        null -> Unit
        is StreamDetection.Found -> {
            val channels = detection.streams.byChannel()
            if (channels.size > 1) {
                AllChannels(channels.size, enabled = !state.isSaving, viewModel::saveAllChannels)
            }
            StreamChoice(channels, state.selectedStream, viewModel::selectStream)
            // None of it played: the brand's usual addresses may.
            if (StreamRole.FullScreen in state.unfound) BrandPicker(viewModel::chooseBrand)
            if (state.form.previewUrl.isNotBlank()) Text(stringResource(Res.string.preview_in_grids), style = MaterialTheme.typography.bodySmall)
        }
        StreamDetection.WrongCredentials -> {
            val gaveNone = remember(detection) { state.form.username.isBlank() && state.form.password.isEmpty() }
            ProblemText(stringResource(if (gaveNone) Res.string.detect_needs_credentials else Res.string.detect_wrong_credentials))
        }
        is StreamDetection.Unreachable -> {
            val otherNetwork = detection.network?.let { stringResource(Res.string.detect_other_network, it) }
            when (detection.failure) {
                FeedFailure.UnknownHost -> ProblemText(stringResource(Res.string.detect_unknown_host))
                FeedFailure.Untrusted -> ProblemText(stringResource(Res.string.detect_untrusted))
                // Whatever refused may not be the camera, on a network this device isn't on.
                FeedFailure.Refused -> {
                    ProblemText(stringResource(Res.string.detect_refused))
                    otherNetwork?.let { ProblemText(it) }
                }
                else -> ProblemText(otherNetwork ?: stringResource(Res.string.detect_unreachable))
            }
        }
        is StreamDetection.TurnedAway -> {
            ProblemText(detection.failure.title())
            Text(detection.failure.hint(), style = MaterialTheme.typography.bodySmall)
        }
        is StreamDetection.UnsupportedCodec -> ProblemText(stringResource(Res.string.detect_unsupported, detection.codec))
        is StreamDetection.NotFound -> {
            Text(stringResource(Res.string.detect_not_found), style = MaterialTheme.typography.bodyMedium)
            BrandPicker(viewModel::chooseBrand)
        }
    }
    UnfoundStreamFields(state, viewModel)
    TextButton(onClick = { viewModel.setAdvanced(true) }) { Text(stringResource(Res.string.advanced_address)) }
}

/** How a camera that was found is reached: the stream chosen for it, and the way to another one. */
@Composable
internal fun FoundConnection(state: CameraEditorUiState, viewModel: CameraEditorViewModel) {
    val channels = state.streams.byChannel()
    if (channels.isNotEmpty()) StreamChoice(channels, state.selectedStream, viewModel::selectStream)
    if (state.form.previewUrl.isNotBlank()) Text(stringResource(Res.string.preview_in_grids), style = MaterialTheme.typography.bodySmall)
    UnfoundStreamFields(state, viewModel)
    TextButton(onClick = viewModel::findAnother, enabled = !state.isSaving) { Text(stringResource(Res.string.use_another_address)) }
}

/** For a recorder, whose cameras can all be added at once. */
@Composable
internal fun AllChannels(count: Int, enabled: Boolean, onAdd: () -> Unit) {
    FilledTonalButton(onClick = onAdd, enabled = enabled) { Text(stringResource(Res.string.add_all_channels, count)) }
    Text(stringResource(Res.string.add_all_channels_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Empty fields for the streams detection couldn't find, each saying so in red until it's filled. */
@Composable
private fun UnfoundStreamFields(state: CameraEditorUiState, viewModel: CameraEditorViewModel) {
    StreamRole.entries.filter { it in state.unfound }.forEach { role ->
        val warning = streamFieldError(state, role)
        OutlinedTextField(
            value = if (role == StreamRole.FullScreen) state.form.url else state.form.previewUrl,
            onValueChange = { viewModel.typeStreamUrl(role, it) },
            label = { Text(stringResource(if (role == StreamRole.FullScreen) Res.string.field_url else Res.string.field_preview_url)) },
            placeholder = { Text(Protocol.Rtsp.urlHint) },
            isError = warning != null,
            supportingText = warning?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** What to say under a stream's field when detection couldn't find it. */
internal val StreamRole.unfoundWarning
    get() = when (this) {
        StreamRole.FullScreen -> Res.string.stream_unfound
        StreamRole.Grids -> Res.string.grid_stream_unfound
    }

@Composable
private fun StreamChoice(channels: List<List<DetectedStream>>, selected: DetectedStream?, onSelect: (DetectedStream) -> Unit) {
    Text(stringResource(Res.string.streams_found), style = MaterialTheme.typography.labelLarge)
    Column(Modifier.selectableGroup()) {
        channels.forEachIndexed { index, streams ->
            if (channels.size > 1) {
                Text(
                    stringResource(Res.string.channel_number, index + 1),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            streams.forEachIndexed { place, stream ->
                val title = when {
                    place == 0 -> Res.string.stream_main
                    stream.isSubStream -> Res.string.stream_sub
                    else -> Res.string.stream_other
                }
                StreamRow(stream, stringResource(title), selected = stream == selected, onSelect = { onSelect(stream) })
            }
        }
    }
}

@Composable
private fun StreamRow(stream: DetectedStream, title: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            val size = if (stream.width != null && stream.height != null) " · ${stream.width} × ${stream.height}" else ""
            Text(title + size)
            val details = listOfNotNull(
                stream.name,
                stringResource(Res.string.stream_sub_body).takeIf { stream.isSubStream },
            ).joinToString(" · ")
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
            (stream.trial as? StreamTrial.Played)?.let { Text(it.measured(), style = MaterialTheme.typography.bodySmall) }
            stream.trial?.problem()?.let { ProblemText(it) }
        }
    }
}

private fun StreamTrial.Played.measured(): String = StreamStats(codec, null, null, framesPerSecond, bytesPerSecond).summary()

/** What's wrong with a stream that did this; `null` for nothing. */
@Composable
private fun StreamTrial.problem(): String? = when (this) {
    is StreamTrial.Played -> when {
        isDecodable == false -> stringResource(Res.string.trial_not_decoded)
        !isSteady -> stringResource(Res.string.trial_unsteady)
        else -> null
    }
    StreamTrial.NoPicture -> stringResource(Res.string.trial_no_picture)
    StreamTrial.Refused -> stringResource(Res.string.trial_refused)
    StreamTrial.NotFound -> stringResource(Res.string.trial_not_found)
    StreamTrial.Unreachable -> stringResource(Res.string.trial_unreachable)
    StreamTrial.Unauthorized -> stringResource(Res.string.detect_wrong_credentials)
    StreamTrial.Forbidden -> FeedFailure.NotAllowed.title()
    is StreamTrial.Unsupported -> stringResource(Res.string.trial_unsupported, codec)
}

/** A search box over the known brands, plus a way out for the rest. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrandPicker(onChoose: (CameraBrand?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val brands = remember(query) {
        CameraBrand.all.filter { it.name.contains(query.trim(), ignoreCase = true) }.sortedBy { it.name.lowercase() }
    }
    val choose = { brand: CameraBrand? ->
        expanded = false
        onChoose(brand)
    }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                expanded = true
            },
            label = { Text(stringResource(Res.string.pick_brand)) },
            placeholder = { Text(stringResource(Res.string.search_brand)) },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            brands.forEach { brand ->
                DropdownMenuItem(text = { Text(brand.name) }, onClick = { choose(brand) })
            }
            DropdownMenuItem(text = { Text(stringResource(Res.string.brand_other)) }, onClick = { choose(null) })
        }
    }
}
