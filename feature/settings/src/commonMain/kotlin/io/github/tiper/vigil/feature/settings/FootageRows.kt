package io.github.tiper.vigil.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.feature.settings.resources.Res
import io.github.tiper.vigil.feature.settings.resources.decimal_separator
import io.github.tiper.vigil.feature.settings.resources.footage_days
import io.github.tiper.vigil.feature.settings.resources.footage_days_forever
import io.github.tiper.vigil.feature.settings.resources.footage_days_value
import io.github.tiper.vigil.feature.settings.resources.footage_delete_all
import io.github.tiper.vigil.feature.settings.resources.footage_delete_all_body
import io.github.tiper.vigil.feature.settings.resources.footage_gigabytes
import io.github.tiper.vigil.feature.settings.resources.footage_limit
import io.github.tiper.vigil.feature.settings.resources.footage_limit_value
import io.github.tiper.vigil.feature.settings.resources.size_gigabytes
import io.github.tiper.vigil.feature.settings.resources.size_megabytes
import io.github.tiper.vigil.ui.components.ActionRow
import io.github.tiper.vigil.ui.components.ChoiceDialog
import io.github.tiper.vigil.ui.components.ConfirmDialog
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How much footage this device keeps, how much it has, and a way to be rid of it. */
@Composable
internal fun FootageRows(footage: FootageUiState, onRetention: (FootageRetention) -> Unit, onDeleteAll: () -> Unit) {
    val retention = footage.retention
    var choosing by remember { mutableStateOf<Choosing?>(null) }
    ActionRow(
        stringResource(Res.string.footage_limit),
        body = stringResource(Res.string.footage_limit_value, retention.maxGigabytes, size(footage.bytes)),
        onClick = { choosing = Choosing.Size },
    )
    ActionRow(stringResource(Res.string.footage_days), body = days(retention.maxDays), onClick = { choosing = Choosing.Days })
    if (footage.bytes > 0) ActionRow(stringResource(Res.string.footage_delete_all), onClick = { choosing = Choosing.Deleting })

    when (choosing) {
        Choosing.Size -> ChoiceDialog(
            title = stringResource(Res.string.footage_limit),
            // What's set stays on offer, even if a later version drops it from the list.
            options = (FootageRetention.GIGABYTES + retention.maxGigabytes).distinct().sorted(),
            selected = retention.maxGigabytes,
            label = { stringResource(Res.string.footage_gigabytes, it) },
            onSelect = { onRetention(retention.copy(maxGigabytes = it)) },
            onDismiss = { choosing = null },
        )
        Choosing.Days -> ChoiceDialog(
            title = stringResource(Res.string.footage_days),
            options = (FootageRetention.DAYS + retention.maxDays).distinct().sortedBy { it ?: Int.MAX_VALUE },
            selected = retention.maxDays,
            label = { days(it) },
            onSelect = { onRetention(retention.copy(maxDays = it)) },
            onDismiss = { choosing = null },
        )
        Choosing.Deleting -> ConfirmDialog(
            title = stringResource(Res.string.footage_delete_all),
            body = stringResource(Res.string.footage_delete_all_body),
            confirm = stringResource(CoreRes.string.delete),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                choosing = null
                onDeleteAll()
            },
            onDismiss = { choosing = null },
            destructive = true,
        )
        null -> Unit
    }
}

private enum class Choosing { Size, Days, Deleting }

@Composable
private fun days(days: Int?): String =
    if (days == null) stringResource(Res.string.footage_days_forever) else pluralStringResource(Res.plurals.footage_days_value, days, days)

/** "340 MB", "3.2 GB". */
@Composable
private fun size(bytes: Long): String {
    if (bytes < 1_000_000_000) return stringResource(Res.string.size_megabytes, (bytes / 1_000_000).toInt())
    val tenths = bytes / 100_000_000
    return stringResource(Res.string.size_gigabytes, "${tenths / 10}${stringResource(Res.string.decimal_separator)}${tenths % 10}")
}
