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
import platform.AVFAudio.AVAudioSessionInterruptionReasonAppWasSuspended
import platform.AVFAudio.AVAudioSessionInterruptionReasonDefault
import platform.AVFAudio.AVAudioSessionInterruptionReasonKey
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationWillEnterForegroundNotification

class AudioSessionTest {
    private val written = mutableListOf<AudioSetting?>()
    private val notifications = NSNotificationCenter()
    private var refused = false
    private val session = AudioSession(
        write = {
            written += it
            !refused
        },
        notifications,
    )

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

    /** The queue opened too early never started, and what comes would pile up in it. */
    @Test
    fun staysSilentWhenSoundTurnedOnDuringAnInterruptionIsRefusedAfterIt() {
        notifications.interrupt()
        session.begin(Sound)
        session.settle()
        refused = true
        notifications.endInterruption(resume = true)
        session.settle()
        assertNull(session.stretch)
    }

    /** Camera sound that Talk had turned off, coming back as an alarm stops Talk: it mustn't cut into the alarm. */
    @Test
    fun soundBackFromAnInterruptedTalkWaitsForTheInterruptionsEnd() {
        interruptTalkOverSound()
        assertEquals(emptyList(), applied())
        assertNull(session.stretch)

        notifications.endInterruption(resume = true)
        assertEquals(listOf<AudioSetting?>(playback), applied())
        assertNotNull(session.stretch)
    }

    /** Talk hears of an interruption and stops at once, maybe on another thread than the one that says it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun knowsOfAnInterruptionBeforeTalkStopsForIt() = runTest {
        session.begin(Sound)
        session.begin(Talk)
        session.end(Sound)
        session.settle()
        written.clear()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            session.interruptions.collect {
                session.end(Talk)
                session.begin(Sound)
            }
        }
        notifications.interrupt()
        assertEquals(emptyList(), applied())
    }

    @Test
    fun pictureInPictureWaitsForTheInterruptionsEndToo() {
        session.begin(PictureInPicture)
        interruptTalkOverSound()
        assertEquals(emptyList(), applied())

        notifications.endInterruption(resume = true)
        assertEquals(listOf<AudioSetting?>(soundInPictureInPicture), applied())
    }

    /** iOS doesn't promise to say that the interruption is over, and the user has asked for sound. */
    @Test
    fun soundTurnedOffAndOnAfterAnInterruptedTalkStartsAtOnce() {
        interruptTalkOverSound()
        session.end(Sound)
        session.begin(Sound)
        assertEquals(playback, applied().last())
        assertNotNull(session.stretch)
    }

    @Test
    fun soundThatWasOffBeforeAnInterruptedTalkStartsAtOnce() {
        session.begin(Talk)
        notifications.interrupt()
        session.end(Talk)
        session.begin(Sound)
        assertEquals(playback, applied().last())
        assertNotNull(session.stretch)
    }

    /** What waited for one interruption has nothing to do with the next. */
    @Test
    fun soundTurnedOnAtOnceAfterATalkThatWasntInterrupted() {
        session.begin(Talk)
        session.end(Sound)
        session.end(Talk)
        notifications.interrupt()
        session.begin(Sound)
        assertEquals(playback, applied().last())
    }

    /** The camera was left during the alarm: other apps are told once it's over, as Talk had stopped their sound. */
    @Test
    fun givesTheSessionUpAfterAnInterruptedTalkWhoseSoundNeverCameBack() {
        session.begin(Sound)
        session.begin(Talk)
        session.end(Sound)
        notifications.interrupt()
        session.end(Talk)
        assertEquals(talk, applied().last())
        notifications.endInterruption(resume = true)
        assertNull(applied().last())
    }

    @Test
    fun comingBackToVigilStartsWhatAnInterruptionStopped() {
        session.begin(PictureInPicture)
        interruptTalkOverSound()
        notifications.postNotificationName(UIApplicationWillEnterForegroundNotification, null)
        assertEquals(listOf<AudioSetting?>(soundInPictureInPicture), applied())
        assertNotNull(session.stretch)
    }

    /** Coming back in the middle of a call: a queue opened then wouldn't play, and what comes would pile up in it. */
    @Test
    fun staysSilentWhenComingBackDuringACallThatKeepsTheSession() {
        session.begin(Sound)
        notifications.interrupt()
        session.settle()
        refused = true
        notifications.postNotificationName(UIApplicationWillEnterForegroundNotification, null)
        session.settle()
        assertNull(session.stretch)

        refused = false
        notifications.endInterruption(resume = true)
        session.settle()
        assertNotNull(session.stretch)
    }

    /** As the camera's screen does: its sound ends as Vigil is left, and begins again after coming back. */
    @Test
    fun staysSilentWhenSoundBeginsDuringACallThatKeepsTheSession() {
        session.begin(Sound)
        notifications.interrupt()
        session.end(Sound)
        session.settle()
        refused = true
        notifications.postNotificationName(UIApplicationWillEnterForegroundNotification, null)
        session.begin(Sound)
        session.settle()
        assertNull(session.stretch)

        refused = false
        session.end(Sound)
        session.begin(Sound)
        session.settle()
        assertNotNull(session.stretch)
    }

    /** A call taken while holding Talk, before the sound came back: giving the session up isn't getting it again. */
    @Test
    fun staysSilentWhenOnlyTalksSessionWasGivenUpDuringTheCall() {
        session.begin(Sound)
        session.begin(Talk)
        session.end(Sound)
        notifications.interrupt()
        session.end(Talk)
        notifications.postNotificationName(UIApplicationWillEnterForegroundNotification, null)
        session.settle()
        refused = true
        session.begin(Sound)
        session.settle()
        assertNull(session.stretch)
    }

    /** Only an interruption silences sound: it may play all the same, as it did before Vigil looked. */
    @Test
    fun aRefusalWithoutAnInterruptionSilencesNothing() {
        refused = true
        session.begin(Sound)
        session.settle()
        assertNotNull(session.stretch)
    }

    @Test
    fun comingBackToVigilWithoutAnInterruptionChangesNothing() {
        session.begin(Sound)
        session.settle()
        val before = session.stretch
        notifications.postNotificationName(UIApplicationWillEnterForegroundNotification, null)
        assertEquals(listOf<AudioSetting?>(playback), applied())
        assertSame(before, session.stretch)
    }

    /** Camera sound on, Talk held, an interruption that stops it, and the sound coming back; [written] is what followed. */
    private fun interruptTalkOverSound() {
        session.begin(Sound)
        session.begin(Talk)
        session.end(Sound)
        session.settle()
        written.clear()
        notifications.interrupt()
        session.end(Talk)
        session.begin(Sound)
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
    mapOf(
        AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeBegan,
        AVAudioSessionInterruptionReasonKey to if (suspended) AVAudioSessionInterruptionReasonAppWasSuspended else AVAudioSessionInterruptionReasonDefault,
    ),
)

internal fun NSNotificationCenter.endInterruption(resume: Boolean) = postNotificationName(
    AVAudioSessionInterruptionNotification,
    null,
    mapOf(
        AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeEnded,
        AVAudioSessionInterruptionOptionKey to if (resume) AVAudioSessionInterruptionOptionShouldResume else 0uL,
    ),
)
