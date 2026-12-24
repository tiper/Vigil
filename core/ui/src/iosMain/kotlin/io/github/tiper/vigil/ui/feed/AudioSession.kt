package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.service.VideoSound
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryOptions
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_sync

/** What can be using the app's audio session. [Sound] is a camera's, footage's or a saved video's. */
internal enum class AudioUse { PictureInPicture, Talk, Sound }

/** A category, mode and options for the audio session. */
internal data class AudioSetting(val category: String?, val mode: String?, val options: AVAudioSessionCategoryOptions)

/**
 * The one writer of the app's audio session, which sets it for everything in use together: each use
 * setting it alone would undo another's. With nothing in use it's given up, and other apps are told
 * they can play again.
 *
 * Changes come from the main thread and the background, and take turns on [writes]: audio hardware can
 * take a while to answer, or never does, which mustn't stop the app. [apply] runs there too, given
 * `null` to give the session up.
 */
@OptIn(ExperimentalForeignApi::class)
internal class AudioSession(private val apply: (AudioSetting?) -> Unit = ::applyToSystem) {
    private val writes = dispatch_queue_create("vigil.audio-session", null)

    /** One entry for each [begin] not yet [end]ed: two players can overlap as screens change. */
    private val uses = mutableListOf<AudioUse>()

    fun begin(use: AudioUse) = change { uses += use }

    fun end(use: AudioUse) = change { uses -= use }

    /** Waits until every change so far has reached the system, as a recorder needs its category first. */
    fun settle() = dispatch_sync(writes) {}

    /** [settle] without holding a thread, for a coroutine: hardware that never answers would keep it. */
    suspend fun awaitSettled() = suspendCancellableCoroutine { waiting -> dispatch_async(writes) { waiting.resume(Unit) } }

    private fun change(update: () -> Unit) = dispatch_async(writes) {
        update()
        apply(setting())
    }

    // Playback plays with the ringer switch on silent too, as a video app would. A picture alone leaves
    // other apps' sound playing; a camera's sound takes over from it.
    private fun setting(): AudioSetting? = when {
        uses.isEmpty() -> null
        AudioUse.Talk in uses -> AudioSetting(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionModeDefault, AVAudioSessionCategoryOptionDefaultToSpeaker)
        AudioUse.Sound in uses -> AudioSetting(
            AVAudioSessionCategoryPlayback,
            if (AudioUse.PictureInPicture in uses) AVAudioSessionModeMoviePlayback else AVAudioSessionModeDefault,
            0u,
        )
        else -> AudioSetting(AVAudioSessionCategoryPlayback, AVAudioSessionModeMoviePlayback, AVAudioSessionCategoryOptionMixWithOthers)
    }

    companion object {
        /** The app's, as iOS gives each app one audio session. */
        val shared = AudioSession()
    }
}

/** A saved video's sound, on the session the cameras' sound uses. */
object SharedVideoSound : VideoSound {
    override fun begin() = AudioSession.shared.begin(AudioUse.Sound)

    override fun end() = AudioSession.shared.end(AudioUse.Sound)
}

@OptIn(ExperimentalForeignApi::class)
private fun applyToSystem(setting: AudioSetting?) {
    AVAudioSession.sharedInstance().apply {
        if (setting == null) {
            setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
            // Whatever plays without a use of its own mustn't be left with Talk's category or movie mode.
            setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, 0u, null)
        } else {
            setCategory(setting.category, setting.mode, setting.options, null)
            // The system only shows picture-in-picture for an app that's playing.
            setActive(true, null)
        }
    }
}
