package io.github.tiper.vigil.feature.settings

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.domain.diagnostics.CrashReport
import io.github.tiper.vigil.domain.diagnostics.CrashRepository
import io.github.tiper.vigil.feature.settings.resources.Res
import io.github.tiper.vigil.feature.settings.resources.crash_dont_report
import io.github.tiper.vigil.feature.settings.resources.crash_question
import io.github.tiper.vigil.feature.settings.resources.crash_question_title
import io.github.tiper.vigil.feature.settings.resources.crash_report
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.compose.resources.stringResource

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class CrashReportViewModel(private val crashes: CrashRepository) : ViewModel() {
    private val _report = MutableStateFlow<String?>(null)

    /** The last crash's report, cleaned, while it waits for an answer. */
    val report: StateFlow<String?> = _report.asStateFlow()

    init {
        launchCatching { _report.value = crashes.waiting() }
    }

    /** Either way the report goes: filed, it lives on GitHub; turned down, it's gone. */
    fun answered() {
        _report.value = null
        launchCatching { crashes.forget() }
    }
}

/**
 * After a crash, shows its report and offers to file it as a public GitHub issue, with the report
 * filled in. Nothing leaves the device unless the user submits that issue.
 */
@Composable
fun CrashReportQuestion(viewModel: CrashReportViewModel = metroViewModel()) {
    val report by viewModel.report.collectAsStateWithLifecycle()
    val text = report ?: return
    val uris = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(Res.string.crash_question_title)) },
        text = {
            Column {
                Text(stringResource(Res.string.crash_question))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.padding(top = 12.dp).heightIn(max = 240.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text,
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
                runCatching { uris.openUri(CrashReport.issueUrl(text)) }
                viewModel.answered()
            }) { Text(stringResource(Res.string.crash_report)) }
        },
        dismissButton = { TextButton(onClick = viewModel::answered) { Text(stringResource(Res.string.crash_dont_report)) } },
    )
}
