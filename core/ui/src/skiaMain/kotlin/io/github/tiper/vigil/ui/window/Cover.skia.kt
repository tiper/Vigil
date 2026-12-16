package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
actual fun Cover(content: @Composable () -> Unit) {
    val properties = DialogProperties(
        dismissOnBackPress = false,
        dismissOnClickOutside = false,
        usePlatformDefaultWidth = false,
        usePlatformInsets = false,
        scrimColor = Color.Transparent,
    )
    Dialog(onDismissRequest = {}, properties = properties, content = content)
}
