package io.github.tiper.vigil.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.core.ui.resources.fold_closed
import io.github.tiper.vigil.core.ui.resources.fold_open
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.theme.isApplePhone
import org.jetbrains.compose.resources.stringResource

/** A screen's top bar: the way back, its title, and whatever else it offers. One of the tabs has no way back, and a bigger title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    val words = @Composable {
        Text(
            title,
            style = when {
                onBack == null -> MaterialTheme.typography.headlineSmall
                isApplePhone -> MaterialTheme.typography.titleMedium
                else -> LocalTextStyle.current
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
    val wayBack = @Composable {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(VigilIcons.Back, contentDescription = stringResource(Res.string.back)) }
        }
    }
    // An iPhone has the title of a page in the middle, and that of a tab at the start.
    if (isApplePhone && onBack != null) {
        CenterAlignedTopAppBar(title = words, navigationIcon = wayBack, actions = actions)
    } else {
        TopAppBar(title = words, navigationIcon = wayBack, actions = actions)
    }
}

/** What a screen with nothing to show says instead, and what can be done about it. Scrolls where it doesn't fit. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
    ) {
        Icon(icon, contentDescription = null, tint = VigilColors.Amber, modifier = Modifier.size(56.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        actions()
    }
}

/** The title of a group of settings or fields. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().semantics { heading() },
    )
}

/** A line that explains: what a screen is for, or what a setting means. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What's wrong with what was just entered or tried, next to it. */
@Composable
fun ProblemText(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

/** The one thing a screen or a step is for. Amber in light as in dark, which the theme's `primary` can't be. */
@Composable
fun MainButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = VigilColors.Amber, contentColor = VigilColors.OnAmber),
        content = content,
    )
}

/** A setting that's on or off; the whole row is the control. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    enabled: Boolean = true,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .overScreenMargin()
            .focusHighlight()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = SCREEN_MARGIN),
    ) {
        RowText(title, body, Modifier.weight(1f))
        if (isApplePhone) {
            AppleSwitch(checked, enabled)
        } else {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = VigilColors.Amber, checkedThumbColor = VigilColors.OnAmber),
            )
        }
    }
}

/** A switch the shape iPhones have them, in Vigil's amber. The row around it is what's pressed, and what's read out. */
@Composable
internal fun AppleSwitch(checked: Boolean, enabled: Boolean) {
    val track by animateColorAsState(if (checked) VigilColors.Amber else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f))
    val offset by animateDpAsState(if (checked) 20.dp else 0.dp)
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .size(width = 51.dp, height = 31.dp)
            .background(track, CircleShape)
            .padding(2.dp),
    ) {
        Box(Modifier.offset(x = offset).size(27.dp).shadow(2.dp, CircleShape).background(Color.White, CircleShape))
    }
}

/** A setting that opens something or does something; the whole row is the button. */
@Composable
fun ActionRow(title: String, modifier: Modifier = Modifier, body: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .overScreenMargin()
            .focusHighlight()
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED)
            .padding(horizontal = SCREEN_MARGIN),
    ) {
        RowText(title, body, Modifier.weight(1f))
    }
}

/** Sets a part of a screen apart without drawing the eye. */
@Composable
fun FaintDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

/**
 * Settings most people never need, behind a row that says how they stand: [summary].
 * The whole row opens and closes it.
 */
@Composable
fun Fold(
    title: String,
    summary: String?,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val turn by animateFloatAsState(if (open) 180f else 0f)
    val state = stringResource(if (open) Res.string.fold_open else Res.string.fold_closed)
    Column(modifier.fillMaxWidth()) {
        FaintDivider()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .overScreenMargin()
                .focusHighlight()
                .clickable(role = Role.Button) { onOpenChange(!open) }
                .semantics {
                    stateDescription = state
                    if (open) collapse { onOpenChange(false); true } else expand { onOpenChange(true); true }
                }
                .padding(horizontal = SCREEN_MARGIN),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (summary != null && !open) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
            }
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(turn),
            )
        }
        AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 20.dp), content = content)
        }
    }
}

/** Takes a row over the screen's margin, for its ripple to reach the edges; the row puts its content back. */
private fun Modifier.overScreenMargin(): Modifier = layout { measurable, constraints ->
    val margin = SCREEN_MARGIN.roundToPx()
    val wider = constraints.copy(minWidth = constraints.minWidth + 2 * margin, maxWidth = constraints.maxWidth + 2 * margin)
    val row = measurable.measure(wider)
    layout(row.width - 2 * margin, row.height) { row.place(-margin, 0) }
}

@Composable
private fun RowText(title: String, body: String?, modifier: Modifier) {
    Column(modifier.padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        body?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Asks before something happens that can't be taken back, or that's easy to regret.
 *
 * @param destructive shows [confirm] in the error colour.
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String?,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = body?.let { { Text(it, Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } },
    )
}

/** From the edge of a screen to what's on it, the same on every one. */
val SCREEN_MARGIN = 16.dp

/** As faint as Material makes what can't be pressed. */
private const val DISABLED = 0.38f
