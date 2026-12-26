package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.feed_retry
import io.github.tiper.vigil.core.ui.resources.footage_not_deleted
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.recording_incomplete
import io.github.tiper.vigil.feature.viewer.resources.recording_kept
import io.github.tiper.vigil.feature.viewer.resources.recording_saved
import io.github.tiper.vigil.feature.viewer.resources.recording_stopped_full
import io.github.tiper.vigil.feature.viewer.resources.recording_stopped_full_incomplete
import io.github.tiper.vigil.feature.viewer.resources.save_failed
import io.github.tiper.vigil.feature.viewer.resources.video_gone
import io.github.tiper.vigil.feature.viewer.resources.watch_saved
import io.github.tiper.vigil.ui.media.describe
import io.github.tiper.vigil.ui.window.clearOfBanner
import org.jetbrains.compose.resources.getString

/**
 * Shows [content] and says how recordings ended, or that some couldn't be deleted. It sits above
 * the screens, since leaving the viewer is one way to end a recording.
 *
 * @param onPlay shows what a recording was saved as, and says whether it could.
 * @param onRetry tries again to save the recordings that were kept.
 * @param overViewer the viewer is showing: stay clear of its controls.
 * @param overRecordings the recordings are, whose controls stack as high either way up.
 * @param onSaying told whether it has something to say just now.
 */
@Composable
fun RecordingResultHost(results: RecordingResults, onPlay: suspend (fileName: String) -> Boolean, onRetry: () -> Unit, overViewer: Boolean, overRecordings: Boolean, onSaying: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(results) {
        results.results.collect { result ->
            if (result !is RecordingResult.Saved) haptics.performHapticFeedback(HapticFeedbackType.Reject)
            val chosen = snackbarHostState.showSnackbar(
                when (result) {
                    is RecordingResult.Saved -> getString(
                        when {
                            result.storageFull && result.incomplete -> Res.string.recording_stopped_full_incomplete
                            result.storageFull -> Res.string.recording_stopped_full
                            result.incomplete -> Res.string.recording_incomplete
                            else -> Res.string.recording_saved
                        },
                        describe(result.media.location),
                    )
                    RecordingResult.Kept -> getString(Res.string.recording_kept)
                    RecordingResult.Failed -> getString(Res.string.save_failed)
                    RecordingResult.NotDeleted -> getString(CoreRes.string.footage_not_deleted)
                },
                actionLabel = when (result) {
                    is RecordingResult.Saved -> getString(Res.string.watch_saved)
                    RecordingResult.Kept -> getString(CoreRes.string.feed_retry)
                    RecordingResult.Failed, RecordingResult.NotDeleted -> null
                },
                duration = if (result is RecordingResult.Kept) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (chosen != SnackbarResult.ActionPerformed) return@collect
            if (result is RecordingResult.Kept) onRetry()
            if (result is RecordingResult.Saved && !onPlay(result.media.fileName)) snackbarHostState.showSnackbar(getString(Res.string.video_gone))
        }
    }
    val saying = snackbarHostState.currentSnackbarData != null
    LaunchedEffect(saying) { onSaying(saying) }
    BoxWithConstraints {
        content()
        val raised = overRecordings || (overViewer && maxHeight > maxWidth)
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).clearOfBanner().clearOfBottomControls(raised),
        )
    }
}

/** Keeps a snackbar above what's along the bottom, which stacks higher if [tall]. */
internal fun Modifier.clearOfBottomControls(tall: Boolean): Modifier = safeDrawingPadding().padding(bottom = if (tall) 216.dp else 88.dp)
