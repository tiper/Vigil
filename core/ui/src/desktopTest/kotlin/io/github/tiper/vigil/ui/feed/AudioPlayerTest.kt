package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.ui.window.LocalCovered
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow

@OptIn(ExperimentalTestApi::class)
class AudioPlayerTest {
    /** As when the app lock closes over a camera with its sound on: nothing behind the PIN screen is heard. */
    @Test
    fun stopsPlayingWhileCovered() = runComposeUiTest {
        var covered by mutableStateOf(false)
        // Played off the UI thread.
        val playing = AtomicBoolean(false)
        val audio = flow<AudioChunk> {
            playing.set(true)
            try {
                awaitCancellation()
            } finally {
                playing.set(false)
            }
        }
        setContent { CompositionLocalProvider(LocalCovered provides covered) { AudioPlayer(audio) } }
        waitUntil(timeoutMillis = 10_000) { playing.get() }

        covered = true
        waitUntil(timeoutMillis = 10_000) { !playing.get() }
    }

    /** The same for sound a platform player plays itself, as the browser's relay does. */
    @Test
    fun aPlayersSoundIsOffWhileCovered() = runComposeUiTest {
        var heard: Boolean? = null
        setContent { CompositionLocalProvider(LocalCovered provides true) { heard = PlayerSound(on = true) {}.silentWhileCovered().on } }
        waitForIdle()
        assertEquals(false, heard)
    }
}
