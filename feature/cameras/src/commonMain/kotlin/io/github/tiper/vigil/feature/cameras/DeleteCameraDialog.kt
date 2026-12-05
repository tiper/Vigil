package io.github.tiper.vigil.feature.cameras

import androidx.compose.runtime.Composable
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.delete_camera_body
import io.github.tiper.vigil.feature.cameras.resources.delete_camera_title
import io.github.tiper.vigil.ui.components.ConfirmDialog
import org.jetbrains.compose.resources.stringResource

/** Asks before the camera called [name] goes. */
@Composable
internal fun DeleteCameraDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(Res.string.delete_camera_title, name),
        body = stringResource(Res.string.delete_camera_body),
        confirm = stringResource(CoreRes.string.delete),
        dismiss = stringResource(CoreRes.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
