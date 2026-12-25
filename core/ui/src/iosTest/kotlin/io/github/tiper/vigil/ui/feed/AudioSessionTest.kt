package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.ui.feed.AudioUse.PictureInPicture
import io.github.tiper.vigil.ui.feed.AudioUse.Sound
import io.github.tiper.vigil.ui.feed.AudioUse.Talk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback

class AudioSessionTest {
    private val written = mutableListOf<AudioSetting?>()
    private val session = AudioSession(write = { written += it })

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
