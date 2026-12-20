package io.github.tiper.vigil.ui.focus

import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput

/** Outlines the element while it, or something inside it, has focus during key navigation. Material's buttons show it by themselves. */
@Composable
fun Modifier.focusHighlight(shape: Shape = RectangleShape): Modifier {
    var focused by remember { mutableStateOf(false) }
    val keyNavigation = lastInput == LastInput.Keys
    val color = MaterialTheme.colorScheme.tertiary
    return onFocusChanged { focused = it.hasFocus }
        .then(if (focused && keyNavigation) Modifier.border(3.dp, color, shape) else Modifier)
}
