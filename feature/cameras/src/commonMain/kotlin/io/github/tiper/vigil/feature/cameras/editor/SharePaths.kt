package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.domain.diagnostics.StreamPathsReport
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.share_paths
import io.github.tiper.vigil.feature.cameras.resources.share_paths_body
import io.github.tiper.vigil.feature.cameras.resources.share_paths_open
import io.github.tiper.vigil.feature.cameras.resources.share_paths_title
import org.jetbrains.compose.resources.stringResource

/**
 * Offers to share [paths] for others with [camera]'s model, as a public GitHub issue the user
 * reads first: nothing leaves the device unless they submit it there.
 */
@Composable
internal fun SharePathsButton(camera: CameraModel, paths: StreamPaths) {
    var asking by remember { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text(stringResource(Res.string.share_paths)) }
    if (!asking) return
    val uris = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(Res.string.share_paths_title)) },
        text = {
            Column {
                Text(stringResource(Res.string.share_paths_body))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.padding(top = 12.dp).heightIn(max = 240.dp),
                ) {
                    SelectionContainer {
                        Text(
                            StreamPathsReport.describe(camera, paths),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { uris.openUri(StreamPathsReport.issueUrl(camera, paths)) }
                asking = false
            }) { Text(stringResource(Res.string.share_paths_open)) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(CoreRes.string.cancel)) } },
    )
}
