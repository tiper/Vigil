package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import io.github.tiper.vigil.ui.window.LocalBannerRoom
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class OutOfReachTest {
    /** How much of the bottom the pictures keep clear of, with an alert's banner taking [room] pixels. */
    private fun covered(room: Int): Dp {
        var covered = Dp.Unspecified
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f), LocalBannerRoom provides mutableIntStateOf(room)) {
                    Scaffold(bottomBar = { OutOfReach(listOf("192.168.1.x")) }) { covered = it.calculateBottomPadding() }
                }
            }
            waitForIdle()
        }
        return covered
    }

    @Test
    fun theLastPicturesScrollClearOfTheLineWhenAnAlertRaisesIt() {
        assertEquals(covered(0) + Dp(200f), covered(200))
    }
}
