package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.footage_not_deleted
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.recording_incomplete
import io.github.tiper.vigil.feature.viewer.resources.recording_stopped_full_incomplete
import kotlin.test.Test
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class RecordingResultHostTest {
    @Test
    fun saysWhenRecordingsCouldNotBeDeleted() = says(RecordingResult.NotDeleted) { getString(CoreRes.string.footage_not_deleted) }

    @Test
    fun saysWhenPartOfAClipCouldNotBeRead() =
        says(RecordingResult.Saved(SavedMedia("a.mov", MediaLocation.Folder("Movies")), incomplete = true)) { getString(Res.string.recording_incomplete, "Movies") }

    @Test
    fun saysBothWhenStorageIsFullAndPartOfAClipCouldNotBeRead() =
        says(RecordingResult.Saved(SavedMedia("a.mov", MediaLocation.Folder("Movies")), storageFull = true, incomplete = true)) {
            getString(Res.string.recording_stopped_full_incomplete, "Movies")
        }

    private fun says(result: RecordingResult, text: suspend () -> String) = runComposeUiTest {
        val results = RecordingResults()
        setContent {
            RecordingResultHost(results, onPlay = { true }, onRetry = {}, overViewer = false, overRecordings = true, onSaying = {}) {}
        }
        results.report(result)
        waitUntilExactlyOneExists(hasText(text()))
    }
}
