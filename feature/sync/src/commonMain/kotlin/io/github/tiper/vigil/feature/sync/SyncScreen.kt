package io.github.tiper.vigil.feature.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.save
import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncPeer
import io.github.tiper.vigil.domain.model.SyncState
import io.github.tiper.vigil.feature.sync.resources.Res
import io.github.tiper.vigil.feature.sync.resources.add_device
import io.github.tiper.vigil.feature.sync.resources.add_device_hint
import io.github.tiper.vigil.feature.sync.resources.code
import io.github.tiper.vigil.feature.sync.resources.device_name
import io.github.tiper.vigil.feature.sync.resources.enter_code
import io.github.tiper.vigil.feature.sync.resources.invalid_code
import io.github.tiper.vigil.feature.sync.resources.none_online
import io.github.tiper.vigil.feature.sync.resources.pair
import io.github.tiper.vigil.feature.sync.resources.pair_this_device
import io.github.tiper.vigil.feature.sync.resources.pair_this_device_hint
import io.github.tiper.vigil.feature.sync.resources.pair_with
import io.github.tiper.vigil.feature.sync.resources.paired
import io.github.tiper.vigil.feature.sync.resources.rename
import io.github.tiper.vigil.feature.sync.resources.seen_nearby
import io.github.tiper.vigil.feature.sync.resources.seen_not_syncing
import io.github.tiper.vigil.feature.sync.resources.stop_syncing
import io.github.tiper.vigil.feature.sync.resources.stop_syncing_confirm
import io.github.tiper.vigil.feature.sync.resources.sync_intro
import io.github.tiper.vigil.feature.sync.resources.sync_title
import io.github.tiper.vigil.feature.sync.resources.sync_unavailable
import io.github.tiper.vigil.feature.sync.resources.synced_with
import io.github.tiper.vigil.feature.sync.resources.this_device
import io.github.tiper.vigil.feature.sync.resources.unreachable
import io.github.tiper.vigil.feature.sync.resources.wrong_code
import io.github.tiper.vigil.feature.sync.resources.your_code
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.FieldDialog
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.components.SectionHeader
import io.github.tiper.vigil.ui.focus.verticalScrollKeepingFocus
import org.jetbrains.compose.resources.stringResource

/** Pairs this device with others and shows who it's syncing with. */
@Composable
fun SyncScreen(onBack: () -> Unit, viewModel: SyncViewModel = metroViewModel()) {
    val state = viewModel.state.collectAsStateWithLifecycle().value
    val pairing by viewModel.pairing.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.sync_title), onBack)
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            when {
                state == null -> CircularProgressIndicator(Modifier.padding(32.dp))
                !state.available -> Text(
                    stringResource(Res.string.sync_unavailable),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.widthIn(max = 600.dp).padding(SCREEN_MARGIN),
                )
                else -> Column(
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScrollKeepingFocus(scroll).padding(SCREEN_MARGIN),
                ) {
                    Hint(stringResource(Res.string.sync_intro))
                    ThisDevice(state, viewModel)
                    if (state.pairingCode != null) {
                        Code(state, viewModel)
                    } else {
                        if (state.paired) Synced(state, viewModel)
                        AddDevice(state.waiting, state.nearby, viewModel)
                    }
                }
            }
        }
    }
    pairing?.let { dialog -> PairDialog(dialog, onPair = viewModel::pair, onDismiss = viewModel::cancelPairing) }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title)
        content()
    }
}

@Composable
private fun ThisDevice(state: SyncState, viewModel: SyncViewModel) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    Section(stringResource(Res.string.this_device)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(state.deviceName, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { renaming = true }) { Text(stringResource(Res.string.rename)) }
        }
        if (state.pairingCode == null) {
            OutlinedButton(onClick = viewModel::showCode) { Text(stringResource(Res.string.pair_this_device)) }
            Text(stringResource(Res.string.pair_this_device_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (renaming) {
        RenameDialog(
            name = state.deviceName,
            onSave = {
                viewModel.rename(it)
                renaming = false
            },
            onDismiss = { renaming = false },
        )
    }
}

@Composable
private fun Code(state: SyncState, viewModel: SyncViewModel) {
    val code = state.pairingCode ?: return
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.your_code, state.deviceName), style = MaterialTheme.typography.bodyLarge)
        // Big and split in two, to read across a room.
        Text(
            code.chunked(4).joinToString(" "),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 48.sp,
            letterSpacing = 4.sp,
        )
        OutlinedButton(onClick = viewModel::hideCode) { Text(stringResource(CoreRes.string.cancel)) }
    }
}

@Composable
private fun Synced(state: SyncState, viewModel: SyncViewModel) {
    val justPaired by viewModel.justPaired.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    Section(stringResource(Res.string.synced_with)) {
        if (justPaired) Text(stringResource(Res.string.paired), style = MaterialTheme.typography.bodyMedium)
        if (state.connected.isEmpty() && state.seen.isEmpty()) {
            Text(stringResource(Res.string.none_online), style = MaterialTheme.typography.bodyMedium)
        } else {
            for (peer in state.connected) Text(peer.name, style = MaterialTheme.typography.bodyLarge)
            // On the network but not syncing. Saying nothing about one reads as "gone".
            for (peer in state.seen) {
                Text(
                    stringResource(Res.string.seen_not_syncing, peer.name),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(onClick = { confirming = true }) { Text(stringResource(Res.string.stop_syncing)) }
    }
    if (confirming) {
        ConfirmDialog(
            title = stringResource(Res.string.stop_syncing),
            body = stringResource(Res.string.stop_syncing_confirm),
            confirm = stringResource(Res.string.stop_syncing),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                confirming = false
                viewModel.leave()
            },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun AddDevice(waiting: List<SyncPeer>, nearby: List<SyncPeer>, viewModel: SyncViewModel) {
    Section(stringResource(Res.string.add_device)) {
        if (waiting.isEmpty()) Text(stringResource(Res.string.add_device_hint), style = MaterialTheme.typography.bodyMedium)
        for (peer in waiting) {
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(peer.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                MainButton(onClick = { viewModel.startPairing(peer) }) { Text(stringResource(Res.string.pair)) }
            }
        }
        // Devices this one can see but can't pair with yet: nothing to tap, but better than
        // an empty section that reads as "found nothing".
        if (nearby.isNotEmpty()) {
            HorizontalDivider()
            Text(
                stringResource(Res.string.seen_nearby),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (peer in nearby) {
                Text(
                    peer.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PairDialog(dialog: PairingDialog, onPair: (String) -> Unit, onDismiss: () -> Unit) {
    var code by rememberSaveable(dialog.peer.id) { mutableStateOf("") }
    val error = when (dialog.result) {
        PairingResult.WrongCode -> stringResource(Res.string.wrong_code)
        PairingResult.InvalidCode -> stringResource(Res.string.invalid_code)
        PairingResult.Unreachable -> stringResource(Res.string.unreachable)
        PairingResult.Paired, null -> null
    }
    FieldDialog(
        title = stringResource(Res.string.pair_with, dialog.peer.name),
        onDismiss = onDismiss,
        confirm = {
            if (dialog.busy) {
                CircularProgressIndicator(Modifier.padding(8.dp))
            } else {
                TextButton(onClick = { onPair(code) }) { Text(stringResource(Res.string.pair)) }
            }
        },
    ) { focus ->
        Text(stringResource(Res.string.enter_code, dialog.peer.name), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase().take(12) },
            label = { Text(stringResource(Res.string.code)) },
            singleLine = true,
            enabled = !dialog.busy,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onPair(code) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

@Composable
private fun RenameDialog(name: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    // Carries on from the end of the name it has.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(name, TextRange(name.length))) }
    val text = field.text
    FieldDialog(
        title = stringResource(Res.string.rename),
        onDismiss = onDismiss,
        confirm = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text(stringResource(CoreRes.string.save)) } },
    ) { focus ->
        OutlinedTextField(
            value = field,
            // A name already longer, as some computers have, can still be shortened.
            onValueChange = { field = if (it.text == text || it.text.length <= maxOf(40, text.length - 1)) it else it.copy(it.text.take(40)) },
            label = { Text(stringResource(Res.string.device_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onSave(text) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}
