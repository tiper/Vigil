package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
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
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy

@Composable
actual fun rememberMicrophone(): Microphone? = IosMicrophone

/** One for the app, as the audio session and the clip's file are: a start stuck in a viewer that's gone holds them too. */
@OptIn(ExperimentalForeignApi::class)
private object IosMicrophone : Microphone {
    private val path = NSTemporaryDirectory() + "vigil-clip.wav"

    /** One given up on is stopped once it starts, and its file deleted, before the next records to it. */
    private val starting = SlowStart<AVAudioRecorder>(START_TIMEOUT_NS, undo = { recorder ->
        recorder.finish()
        deleteClip()
    })

    override val isAllowed: Boolean
        get() = AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionGranted

    /** Refused once, iOS never asks again, and answers that at once. */
    override fun request(onRefused: () -> Unit) {
        AVAudioSession.sharedInstance().requestRecordPermission { allowed -> if (!allowed) dispatch_async(dispatch_get_main_queue()) { onRefused() } }
    }

    override fun openSettings() {
        UIApplication.sharedApplication.openURL(NSURL(string = UIApplicationOpenSettingsURLString), emptyMap<Any?, Any>(), null)
    }

    override fun start(): Boolean = starting.start(::record)

    private fun record(): AVAudioRecorder? {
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
        if (recorder.recordForDuration(seconds)) return recorder
        session.setCategory(AVAudioSessionCategoryPlayback, null)
        return null
    }

    override fun stop(): ByteArray? {
        if (!starting.isPending) return ByteArray(0)
        val recorder = starting.stop() ?: return null
        recorder.finish()
        val file = NSData.dataWithContentsOfFile(path) ?: return null
        deleteClip()
        return wavSamples(file.toByteArray())
    }

    private fun deleteClip() {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }

    private fun AVAudioRecorder.finish() {
        stop()
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null)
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
