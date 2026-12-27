package io.github.tiper.vigil.feature.cameras

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.not_saved
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.camera_not_deleted
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.getString

/** A change on a camera screen that couldn't be stored, as on a full disk. */
enum class ChangeFailure { NotSaved, NotDeleted }

/** Says each of the [failures], with a buzz: the latest in place of the one before. */
@Composable
internal fun rememberChangeFailures(failures: Flow<ChangeFailure>): SnackbarHostState {
    val haptics = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(failures) {
        failures.collectLatest { failure ->
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            snackbar.showSnackbar(
                when (failure) {
                    ChangeFailure.NotSaved -> getString(CoreRes.string.not_saved)
                    ChangeFailure.NotDeleted -> getString(Res.string.camera_not_deleted)
                },
            )
        }
    }
    return snackbar
}
