package io.github.tiper.vigil.feature.cameras.onvif

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.close
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.already_added
import io.github.tiper.vigil.feature.cameras.resources.discovery_unsupported
import io.github.tiper.vigil.feature.cameras.resources.enter_address
import io.github.tiper.vigil.feature.cameras.resources.error_discovery
import io.github.tiper.vigil.feature.cameras.resources.no_devices_found
import io.github.tiper.vigil.feature.cameras.resources.onvif_title
import io.github.tiper.vigil.feature.cameras.resources.scan_again
import io.github.tiper.vigil.feature.cameras.resources.scanning
import org.jetbrains.compose.resources.stringResource

/** Adding a camera: what the scan found, which the camera editor sets up through [onAddCamera] (`null` for typing an address). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnvifSetupScreen(onBack: () -> Unit, onAddCamera: (DiscoveredDevice?) -> Unit, viewModel: OnvifSetupViewModel = metroViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val addedHosts by viewModel.addedHosts.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.onvif_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(CoreRes.string.close))
                    }
                },
                actions = {
                    if (state.discoverySupported) {
                        IconButton(onClick = viewModel::scan, enabled = !state.isBusy) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(Res.string.scan_again))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.size(4.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    val message = when {
                        !state.discoverySupported -> Res.string.discovery_unsupported
                        state.failed -> Res.string.error_discovery
                        state.isBusy -> Res.string.scanning
                        state.devices.isEmpty() -> Res.string.no_devices_found
                        else -> null
                    }
                    if (message != null) {
                        Text(stringResource(message), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(state.devices, key = { it.url }) { device ->
                    ListItem(
                        headlineContent = { Text(device.name ?: device.hardware ?: device.url) },
                        supportingContent = {
                            val added = stringResource(Res.string.already_added).takeIf { device.host in addedHosts }
                            Text(listOfNotNull(device.hardware.takeIf { device.name != null }, device.protocol, device.authority, added).joinToString(" · "))
                        },
                        modifier = Modifier.clickable { onAddCamera(device) },
                    )
                    HorizontalDivider()
                }
                item {
                    OutlinedButton(onClick = { onAddCamera(null) }, modifier = Modifier.padding(16.dp)) {
                        Text(stringResource(Res.string.enter_address))
                    }
                }
            }
        }
    }
}
