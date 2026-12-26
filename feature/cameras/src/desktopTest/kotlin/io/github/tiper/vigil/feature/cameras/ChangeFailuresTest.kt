package io.github.tiper.vigil.feature.cameras

import androidx.compose.material3.SnackbarHost
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.not_saved
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.camera_not_deleted
import kotlin.test.Test
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class ChangeFailuresTest {
    @Test
    fun saysWhatWasntSavedOrDeleted() {
        mapOf(ChangeFailure.NotSaved to CoreRes.string.not_saved, ChangeFailure.NotDeleted to Res.string.camera_not_deleted).forEach { (failure, words) ->
            runComposeUiTest {
                val failures = flowOf(failure)
                setContent { SnackbarHost(rememberChangeFailures(failures)) }
                waitUntilExactlyOneExists(hasText(getString(words)))
            }
        }
    }
}
