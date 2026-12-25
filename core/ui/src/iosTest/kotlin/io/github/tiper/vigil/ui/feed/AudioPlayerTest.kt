package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSNotificationCenter
import platform.posix.usleep

class AudioPlayerTest {
    private val speaker = Speaker()
    private var setting: AudioSetting? = null

    /** Whether the speaker was still open each time the session was given up. */
    private val openWhenGivenUp = mutableListOf<Boolean>()

    private val notifications = NSNotificationCenter()
    private val session = AudioSession(notifications = notifications, write = {
        if (it == null) openWhenGivenUp += speaker.isOpen
        usleep(50_000u) // Slow enough that anything not waiting for it runs first.
        setting = it
        true
    })

    @Test
    fun setsTheSessionBeforeSoundPlays() = runTest {
        playSound(flow { assertNotNull(setting) }, speaker, session)
    }

    /** How sound stops in the app: a camera's never ends by itself. */
    @Test
    fun closesTheSpeakerBeforeGivingTheSessionUpWhenCancelled() = runTest {
        val playing = CompletableDeferred<Unit>()
        val sound = launch {
            playSound(
                flow {
                    emit(CHUNK)
                    playing.complete(Unit)
                    awaitCancellation()
                },
                speaker,
                session,
            )
        }
        playing.await()
        sound.cancelAndJoin()
        session.settle()
        assertEquals(listOf(false), openWhenGivenUp)
    }

    @Test
    fun closesTheSpeakerBeforeGivingTheSessionUp() = runTest {
        playSound(flow { emit(CHUNK) }, speaker, session)
        session.settle()
        assertEquals(listOf(false), openWhenGivenUp)
    }

    /** The queue an interruption stopped doesn't play again, and what comes meanwhile would pile up in it. */
    @Test
    fun isSilentDuringAnInterruptionAndPlaysAfterIt() = runTest {
        val open = mutableListOf<Boolean>()
        playSound(
            flow {
                emit(CHUNK)
                open += speaker.isOpen
                notifications.interrupt()
                session.settle()
                emit(CHUNK)
                open += speaker.isOpen
                notifications.endInterruption(resume = true)
                session.settle()
                emit(CHUNK)
                open += speaker.isOpen
            },
            speaker,
            session,
        )
        assertEquals(listOf(true, false, true), open)
    }

    private companion object {
        val CHUNK = AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(320))
    }
}
