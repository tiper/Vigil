package io.github.tiper.vigil.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** The menu a button opens, as round as the rest of Vigil. [atTheEdge] keeps one under a button in the corner off the screen's edge. */
@Composable
fun OptionsMenu(expanded: Boolean, onDismiss: () -> Unit, atTheEdge: Boolean = false, content: @Composable OptionsMenuScope.() -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(if (atTheEdge) (-8).dp else 0.dp, 0.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        OptionsMenuScope(onDismiss).content()
    }
}

/** Inside an [OptionsMenu], which closes once something in it is chosen. */
class OptionsMenuScope internal constructor(private val close: () -> Unit) {
    /** Closes the menu, and then does what was chosen. */
    fun choose(then: () -> Unit) {
        close()
        then()
    }
}

/**
 * One thing to do in an [OptionsMenu].
 *
 * @param checked whether it's on, for one that turns something on or off: ticked, which a screen reader is told too.
 */
@Composable
fun OptionsMenuScope.MenuItem(text: String, icon: ImageVector, enabled: Boolean = true, checked: Boolean? = null, destructive: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        trailingIcon = if (checked == true) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null,
        onClick = { choose(onClick) },
        enabled = enabled,
        colors = if (destructive) {
            MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error, leadingIconColor = MaterialTheme.colorScheme.error)
        } else {
            MenuDefaults.itemColors()
        },
        modifier = if (checked == null) Modifier else Modifier.semantics { toggleableState = ToggleableState(checked) },
    )
}

/** One of several in an [OptionsMenu] of which one is chosen. */
@Composable
fun OptionsMenuScope.ChoiceMenuItem(text: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        // The room is kept for the tick, so that the names line up.
        leadingIcon = { if (selected) Icon(Icons.Default.Check, contentDescription = null) },
        onClick = { choose(onClick) },
        modifier = Modifier.semantics { this.selected = selected },
    )
}
