package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.ui.feed.AudioUse.PictureInPicture
import io.github.tiper.vigil.ui.feed.AudioUse.Sound
import io.github.tiper.vigil.ui.feed.AudioUse.Talk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionInterruptionWasSuspendedKey
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.Foundation.NSNotificationCenter

class AudioSessionTest {
    private val written = mutableListOf<AudioSetting?>()
    private val notifications = NSNotificationCenter()
    private val session = AudioSession(write = { written += it }, notifications)

    /** What reached the system, once all of it has. */
    private fun applied(): List<AudioSetting?> {
        session.settle()
        return written
    }

    private val pictureInPicture = AudioSetting(AVAudioSessionCategoryPlayback, AVAudioSessionModeMoviePlayback, AVAudioSessionCategoryOptionMixWithOthers)
    private val soundInPictureInPicture = AudioSetting(AVAudioSessionCategoryPlayback, AVAudioSessionModeMoviePlayback, 0u)
    private val talk = AudioSetting(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionModeDefault, AVAudioSessionCategoryOptionDefaultToSpeaker)
    private val playback = AudioSetting(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, 0u)

    @Test
    fun pictureInPictureGetsItsSettingBackAfterTalk() {
        session.begin(PictureInPicture)
        session.begin(Talk)
        session.end(Talk)
        assertEquals(listOf(pictureInPicture, talk, pictureInPicture), applied())
    }

    @Test
    fun pictureInPictureGetsItsSettingBackAfterSound() {
        session.begin(PictureInPicture)
        session.begin(Sound)
        session.end(Sound)
        assertEquals(listOf(pictureInPicture, soundInPictureInPicture, pictureInPicture), applied())
    }

    @Test
    fun soundAloneIsPlainPlayback() {
        session.begin(Sound)
        assertEquals(playback, applied().last())
    }

    @Test
    fun talkRecordsWhateverElseIsOn() {
        session.begin(PictureInPicture)
        session.begin(Sound)
        session.begin(Talk)
        assertEquals(talk, applied().last())
    }

    @Test
    fun soundKeepsPlayingWhileAnotherPlayerStillDoes() {
        session.begin(PictureInPicture)
        session.begin(Sound)
        session.begin(Sound)
        session.end(Sound)
        assertEquals(soundInPictureInPicture, applied().last())
    }

    @Test
    fun anEndWithoutABeginEndsNothingElse() {
        session.begin(PictureInPicture)
        session.end(Talk)
        assertEquals(pictureInPicture, applied().last())
    }

    @Test
    fun givesTheSessionUpOnceNothingUsesIt() {
        session.begin(PictureInPicture)
        session.end(PictureInPicture)
        assertNull(applied().last())
    }

    @Test
    fun setsTheSessionAgainOnceAnInterruptionIsOver() {
        session.begin(PictureInPicture)
        val before = session.stretch
        notifications.interrupt()
        assertEquals(listOf<AudioSetting?>(pictureInPicture), applied())
        assertNull(session.stretch)

        notifications.endInterruption(resume = true)
        assertEquals(listOf<AudioSetting?>(pictureInPicture, pictureInPicture), applied())
        assertNotNull(session.stretch)
        assertNotSame(before, session.stretch)
    }

    /** As when another app has started playing for good. */
    @Test
    fun leavesTheSoundToOthersWhenNotToldToResume() {
        session.begin(Sound)
        notifications.interrupt()
        notifications.endInterruption(resume = false)
        assertEquals(listOf<AudioSetting?>(playback), applied())
        assertNull(session.stretch)
    }

    /** iOS doesn't promise to say that an interruption is over. */
    @Test
    fun soundTurnedOnAgainDoesntWaitForTheInterruptionsEnd() {
        session.begin(Sound)
        notifications.interrupt()
        session.end(Sound)
        session.begin(Sound)
        assertEquals(playback, applied().last())
        assertNotNull(session.stretch)
    }

    /** Sound turned on too early, during a call say, has a queue that never started. */
    @Test
    fun soundTurnedOnDuringAnInterruptionStartsAfreshAfterIt() {
        notifications.interrupt()
        session.begin(Sound)
        session.settle()
        val during = session.stretch
        notifications.endInterruption(resume = true)
        session.settle()
        assertNotSame(during, session.stretch)
    }

    @Test
    fun anInterruptionWithNothingInUseTakesNoSession() {
        notifications.interrupt()
        notifications.endInterruption(resume = true)
        assertEquals(emptyList(), applied())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun saysWhenItsInterruptedAndNotWhenItsOver() = runTest {
        val heard = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { session.interruptions.toList(heard) }
        notifications.interrupt()
        notifications.endInterruption(resume = true)
        assertEquals(1, heard.size)
    }

    /** Before iOS 16, Vigil hears of it only once it's back, when it may be playing again. */
    @Test
    fun beingSuspendedIsNoInterruption() {
        session.begin(Sound)
        val before = session.stretch
        notifications.interrupt(suspended = true)
        session.settle()
        assertSame(before, session.stretch)
    }

    @Test
    fun leavesTheAppOnPlaybackAfterTalk() {
        val system = AudioSession()
        system.begin(Talk)
        system.settle()
        assertEquals(AVAudioSessionCategoryPlayAndRecord, AVAudioSession.sharedInstance().category)
        system.end(Talk)
        system.settle()
        assertEquals(AVAudioSessionCategoryPlayback, AVAudioSession.sharedInstance().category)
    }

    @Test
    fun leavesTheAppOutOfMovieModeAfterPictureInPicture() {
        val system = AudioSession()
        system.begin(PictureInPicture)
        system.end(PictureInPicture)
        system.settle()
        assertEquals(AVAudioSessionModeDefault, AVAudioSession.sharedInstance().mode)
    }
}

/** Says what iOS says when a call, an alarm or Siri takes the sound. */
internal fun NSNotificationCenter.interrupt(suspended: Boolean = false) = postNotificationName(
    AVAudioSessionInterruptionNotification,
    null,
    mapOf(AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeBegan, AVAudioSessionInterruptionWasSuspendedKey to suspended),
)

internal fun NSNotificationCenter.endInterruption(resume: Boolean) = postNotificationName(
    AVAudioSessionInterruptionNotification,
    null,
    mapOf(
        AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeEnded,
        AVAudioSessionInterruptionOptionKey to if (resume) AVAudioSessionInterruptionOptionShouldResume else 0uL,
    ),
)
