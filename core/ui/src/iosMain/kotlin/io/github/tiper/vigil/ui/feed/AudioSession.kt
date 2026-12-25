package io.github.tiper.vigil.ui.feed

import kotlin.concurrent.Volatile
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryOptions
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionReasonAppWasSuspended
import platform.AVFAudio.AVAudioSessionInterruptionReasonKey
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.UIKit.UIApplicationWillEnterForegroundNotification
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
 * take a while to answer, or never does, which mustn't stop the app. [write] runs there too, given
 * `null` to give the session up, and says whether the system activated it or gave it up.
 *
 * The system can take the session away, for a call, an alarm or Siri. It's set again once that's over, if
 * the system says that sound should resume, when the user comes back to Vigil, or when something new
 * begins: the system doesn't promise to say that it's over.
 */
@OptIn(ExperimentalForeignApi::class)
internal class AudioSession(
    private val write: (AudioSetting?) -> Boolean = ::writeToSystem,
    notifications: NSNotificationCenter = NSNotificationCenter.defaultCenter,
) {
    private val writes = dispatch_queue_create("vigil.audio-session", null)

    /** One entry for each [begin] not yet [end]ed: two players can overlap as screens change. */
    private val uses = mutableListOf<AudioUse>()

    private val _interruptions = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each time the system takes the sound and the microphone away, for a call, an alarm or Siri. */
    val interruptions: Flow<Unit> = _interruptions.asSharedFlow()

    /**
     * The time between two interruptions, or `null` from the start of one until the session is set again,
     * which the system can refuse while a call goes on. iOS doesn't start an Audio Queue again after an
     * interruption, so sound opens a new one for each.
     */
    @Volatile
    var stretch: Any? = Any()
        private set

    /** Sound was turned off for Talk. If an interruption stops Talk, that sound coming back isn't the user asking for it. */
    private var soundWaits = false

    init {
        notifications.addObserverForName(AVAudioSessionInterruptionNotification, null, null) { notification ->
            interruptionChanged(notification?.userInfo.orEmpty())
        }
        notifications.addObserverForName(UIApplicationWillEnterForegroundNotification, null, null) {
            dispatch_async(writes) { if (stretch == null) resume() }
        }
    }

    fun begin(use: AudioUse) = dispatch_async(writes) {
        uses += use
        if (stretch != null) write(setting()) else if (use != AudioUse.Sound || !soundWaits) resume()
    }

    fun end(use: AudioUse) = dispatch_async(writes) {
        uses -= use
        when (use) {
            AudioUse.Sound -> soundWaits = AudioUse.Talk in uses
            AudioUse.Talk -> if (stretch != null) soundWaits = false
            AudioUse.PictureInPicture -> Unit
        }
        // During an interruption the session is only given up, and not while sound may be about to come back to it.
        if (stretch != null || (uses.isEmpty() && !soundWaits)) write(setting())
    }

    /** Waits until every change so far has reached the system, as a recorder needs its category first. */
    fun settle() = dispatch_sync(writes) {}

    /** [settle] without holding a thread, for a coroutine: hardware that never answers would keep it. */
    suspend fun awaitSettled() = suspendCancellableCoroutine { waiting -> dispatch_async(writes) { waiting.resume(Unit) } }

    private fun interruptionChanged(info: Map<Any?, *>) {
        fun value(key: String?) = (info[key] as? NSNumber)?.unsignedLongValue
        if (value(AVAudioSessionInterruptionTypeKey) == AVAudioSessionInterruptionTypeBegan) {
            // Before iOS 16, being suspended counts as one, and Vigil hears of it only once it's back, maybe playing again.
            if (value(AVAudioSessionInterruptionReasonKey) == AVAudioSessionInterruptionReasonAppWasSuspended) return
            // First, so that whatever stops on hearing of it finds the session interrupted.
            dispatch_async(writes) { stretch = null }
            _interruptions.tryEmit(Unit)
        } else if ((value(AVAudioSessionInterruptionOptionKey) ?: 0uL) and AVAudioSessionInterruptionOptionShouldResume != 0uL) {
            dispatch_async(writes) { resume() }
        }
    }

    /** Sets the session again after an interruption. With nothing left in use, only Talk's is still to be given up. */
    private fun resume() {
        if (uses.isEmpty() && !soundWaits) return
        soundWaits = false
        stretch = if (write(setting()) && uses.isNotEmpty()) Any() else null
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

@OptIn(ExperimentalForeignApi::class)
private fun writeToSystem(setting: AudioSetting?): Boolean = with(AVAudioSession.sharedInstance()) {
    if (setting == null) {
        val givenUp = setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
        // Whatever plays without a use of its own mustn't be left with Talk's category or movie mode.
        setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, 0u, null)
        givenUp
    } else {
        setCategory(setting.category, setting.mode, setting.options, null)
        // The system only shows picture-in-picture for an app that's playing.
        setActive(true, null)
    }
}
