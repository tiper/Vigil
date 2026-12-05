package io.github.tiper.vigil.ui.notifications

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.notifications_off
import io.github.tiper.vigil.core.ui.resources.notifications_turn_on
import org.jetbrains.compose.resources.stringResource

/** Says that an alert that's on can't reach anyone, and the way to fix that. */
@Composable
fun NotificationsOffRow(onTurnOn: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.notifications_off), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onTurnOn) { Text(stringResource(Res.string.notifications_turn_on)) }
    }
}
