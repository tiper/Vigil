package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.footage_not_deleted
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import kotlin.test.Test
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class RecordingResultHostTest {
    @Test
    fun saysWhenRecordingsCouldNotBeDeleted() = runComposeUiTest {
        val results = RecordingResults()
        setContent {
            RecordingResultHost(results, onPlay = { true }, onRetry = {}, overViewer = false, overRecordings = true, onSaying = {}) {}
        }
        results.report(RecordingResult.NotDeleted)
        waitUntilExactlyOneExists(hasText(getString(CoreRes.string.footage_not_deleted)))
    }
}
