package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.web_ptz
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_axis
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_body
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_brand
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_dahua
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_find
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_foscam
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_foscam_legacy
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_hikvision
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_not_found
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_off
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_onvif
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_reolink
import io.github.tiper.vigil.feature.cameras.resources.web_ptz_url
import org.jetbrains.compose.resources.stringResource

/** Pan and tilt for cameras without ONVIF, through the brand's web interface. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebPtzSection(
    state: CameraEditorUiState,
    onChoose: (WebPtzBrand?) -> Unit,
    onFind: () -> Unit,
    onUrlChange: (String) -> Unit,
) {
    Text(stringResource(Res.string.web_ptz), style = MaterialTheme.typography.labelLarge)
    if (state.onvifInUse?.supportsPtz == true) {
        Text(stringResource(Res.string.web_ptz_onvif), style = MaterialTheme.typography.bodySmall)
        return
    }
    Text(stringResource(Res.string.web_ptz_body), style = MaterialTheme.typography.bodySmall)
    val webPtz = state.form.webPtz
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        var open by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = Modifier.weight(1f)) {
            OutlinedTextField(
                value = stringResource(webPtz?.brand.label),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text(stringResource(Res.string.web_ptz_brand)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
            )
            ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                (listOf(null) + WebPtzBrand.entries).forEach { brand ->
                    DropdownMenuItem(
                        text = { Text(stringResource(brand.label)) },
                        onClick = {
                            open = false
                            onChoose(brand)
                        },
                    )
                }
            }
        }
        if (state.webPtzSearch == WebPtzSearch.Searching) {
            CircularProgressIndicator(Modifier.size(24.dp))
        } else {
            OutlinedButton(onClick = onFind) { Text(stringResource(Res.string.web_ptz_find)) }
        }
    }
    if (state.webPtzSearch == WebPtzSearch.NotFound) {
        Text(stringResource(Res.string.web_ptz_not_found), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    if (webPtz != null) {
        OutlinedTextField(
            value = webPtz.url,
            onValueChange = onUrlChange,
            label = { Text(stringResource(Res.string.web_ptz_url)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val WebPtzBrand?.label
    get() = when (this) {
        null -> Res.string.web_ptz_off
        WebPtzBrand.Hikvision -> Res.string.web_ptz_hikvision
        WebPtzBrand.Dahua -> Res.string.web_ptz_dahua
        WebPtzBrand.Reolink -> Res.string.web_ptz_reolink
        WebPtzBrand.Axis -> Res.string.web_ptz_axis
        WebPtzBrand.Foscam -> Res.string.web_ptz_foscam
        WebPtzBrand.FoscamLegacy -> Res.string.web_ptz_foscam_legacy
    }
