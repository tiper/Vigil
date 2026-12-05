package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.tiper.vigil.domain.model.MAX_SPEAKER_CLIP_BYTES
import io.github.tiper.vigil.domain.model.SPEAKER_CLIP
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfFile
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.DISPATCH_QUEUE_PRIORITY_HIGH
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_t
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import platform.posix.memcpy

@Composable
actual fun rememberMicrophone(): Microphone? = remember { IosMicrophone() }

@OptIn(ExperimentalForeignApi::class)
private class IosMicrophone : Microphone {
    private val path = NSTemporaryDirectory() + "vigil-clip.wav"
    private var recorder: AVAudioRecorder? = null
    private var starting: dispatch_semaphore_t = null

    override val isAllowed: Boolean
        get() = AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionGranted

    override fun request() {
        // Refused once, iOS never asks again: only its settings can undo that.
        if (AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionDenied) {
            UIApplication.sharedApplication.openURL(NSURL(string = UIApplicationOpenSettingsURLString), emptyMap<Any?, Any>(), null)
        } else {
            AVAudioSession.sharedInstance().requestRecordPermission { }
        }
    }

    /** Audio hardware can take a while to answer, or never does, which mustn't stop the app. */
    override fun start(): Boolean {
        if (starting != null) return false
        val started = dispatch_semaphore_create(0)
        starting = started
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_HIGH.toLong(), 0u)) {
            record()
            dispatch_semaphore_signal(started)
        }
        return true
    }

    private fun record() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionCategoryOptionDefaultToSpeaker, null)
        session.setActive(true, null)
        val settings = mapOf<Any?, Any>(
            AVFormatIDKey to kAudioFormatLinearPCM,
            AVSampleRateKey to SPEAKER_CLIP.sampleRate.toDouble(),
            AVNumberOfChannelsKey to SPEAKER_CLIP.channels,
            AVLinearPCMBitDepthKey to 16,
            AVLinearPCMIsFloatKey to false,
            AVLinearPCMIsBigEndianKey to false,
        )
        val recorder = AVAudioRecorder(NSURL.fileURLWithPath(path), settings, null)
        val seconds = MAX_SPEAKER_CLIP_BYTES.toDouble() / (SPEAKER_CLIP.sampleRate * 2)
        if (recorder.recordForDuration(seconds)) {
            this.recorder = recorder
        } else {
            session.setCategory(AVAudioSessionCategoryPlayback, null)
        }
    }

    override fun stop(): ByteArray? {
        val started = starting ?: return ByteArray(0)
        val answered = dispatch_semaphore_wait(started, dispatch_time(DISPATCH_TIME_NOW, START_TIMEOUT_NS)) == 0L
        // Left set if it's still stuck, as another recording would only join it.
        if (!answered) return null
        starting = null
        val recorder = recorder ?: return null
        recorder.stop()
        this.recorder = null
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null)
        val file = NSData.dataWithContentsOfFile(path) ?: return null
        NSFileManager.defaultManager.removeItemAtPath(path, null)
        return wavSamples(file.toByteArray())
    }

    private fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { bytes ->
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    }
}

private const val START_TIMEOUT_NS = 500_000_000L

/** What's in a WAV file's `data` chunk. */
internal fun wavSamples(wav: ByteArray): ByteArray {
    fun size(at: Int) = (0 until 4).sumOf { (wav[at + it].toInt() and 0xFF) shl (8 * it) }
    var at = 12
    while (at + 8 <= wav.size) {
        val length = size(at + 4)
        if (wav.decodeToString(at, at + 4) == "data") return wav.copyOfRange(at + 8, minOf(at + 8 + length, wav.size))
        at += 8 + length + length % 2
    }
    return ByteArray(0)
}
