package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import platform.AudioToolbox.AudioQueueAllocateBuffer
import platform.AudioToolbox.AudioQueueBufferRef
import platform.AudioToolbox.AudioQueueBufferRefVar
import platform.AudioToolbox.AudioQueueDispose
import platform.AudioToolbox.AudioQueueEnqueueBuffer
import platform.AudioToolbox.AudioQueueFreeBuffer
import platform.AudioToolbox.AudioQueueNewOutput
import platform.AudioToolbox.AudioQueueRef
import platform.AudioToolbox.AudioQueueRefVar
import platform.AudioToolbox.AudioQueueStart
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.AudioStreamPacketDescription
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.CoreAudioTypes.kAudioFormatOpus
import platform.CoreAudioTypes.kLinearPCMFormatFlagIsPacked
import platform.CoreAudioTypes.kLinearPCMFormatFlagIsSignedInteger
import platform.posix.memcpy

@Composable
internal actual fun PlatformAudioPlayer(audio: Flow<AudioChunk>) {
    LaunchedEffect(audio) {
        withContext(Dispatchers.Default) { playSound(audio) }
    }
}

/**
 * Plays [audio] until it's cancelled, with [session] set before [speaker] starts and until it has stopped.
 * What comes during an interruption isn't played, and [speaker] starts afresh after it.
 */
internal suspend fun playSound(audio: Flow<AudioChunk>, speaker: Speaker = Speaker(), session: AudioSession = AudioSession.shared) {
    session.begin(AudioUse.Sound)
    try {
        session.awaitSettled()
        var stretch = session.stretch
        audio.collect { chunk ->
            val now = session.stretch
            if (now !== stretch) speaker.close()
            stretch = now
            if (now != null) speaker.play(chunk)
        }
    } finally {
        speaker.close()
        session.end(AudioUse.Sound)
    }
}

/**
 * Plays chunks through an Audio Queue, which takes PCM, AAC and Opus alike. Each chunk gets its own
 * buffer, freed once played.
 */
@OptIn(ExperimentalForeignApi::class)
internal class Speaker {
    private var queue: AudioQueueRef? = null
    private var queueFormat: AudioFormat? = null

    /** When the audio queued so far finishes playing, assuming it plays in real time. */
    private var queuedUntil = TimeSource.Monotonic.markNow()

    /** Whether an Audio Queue is open for the current format. */
    val isOpen: Boolean get() = queue != null

    fun play(chunk: AudioChunk) {
        val format = chunk.format
        if (format != queueFormat) {
            close()
            queue = newQueue(format) ?: return
            queueFormat = format
        }
        val queue = queue ?: return
        val now = TimeSource.Monotonic.markNow()
        if (queuedUntil < now) queuedUntil = now // Ran dry: playing resumes from now.
        if (queuedUntil - now > MAX_LATENCY_MS.milliseconds) return // Too late to be worth playing.
        queuedUntil += (format.samples(chunk.data).toDouble() / format.sampleRate).seconds

        memScoped {
            val buffer = alloc<AudioQueueBufferRefVar>()
            if (AudioQueueAllocateBuffer(queue, chunk.data.size.toUInt(), buffer.ptr) != 0) return
            val pointed = buffer.value!!.pointed
            chunk.data.usePinned { memcpy(pointed.mAudioData, it.addressOf(0), chunk.data.size.toULong()) }
            pointed.mAudioDataByteSize = chunk.data.size.toUInt()
            if (format is AudioFormat.Compressed) {
                val packet = alloc<AudioStreamPacketDescription>().apply {
                    mStartOffset = 0
                    mDataByteSize = chunk.data.size.toUInt()
                    mVariableFramesInPacket = 0u
                }
                AudioQueueEnqueueBuffer(queue, buffer.value, 1u, packet.ptr)
            } else {
                AudioQueueEnqueueBuffer(queue, buffer.value, 0u, null)
            }
        }
    }

    private fun newQueue(format: AudioFormat): AudioQueueRef? = memScoped {
        val description = alloc<AudioStreamBasicDescription>().apply {
            mSampleRate = format.sampleRate.toDouble()
            mChannelsPerFrame = format.channels.toUInt()
            when (format) {
                is AudioFormat.Pcm16 -> {
                    mFormatID = kAudioFormatLinearPCM
                    mFormatFlags = kLinearPCMFormatFlagIsSignedInteger or kLinearPCMFormatFlagIsPacked
                    mBitsPerChannel = 16u
                    mFramesPerPacket = 1u
                    mBytesPerFrame = (2 * format.channels).toUInt()
                    mBytesPerPacket = mBytesPerFrame
                }
                is AudioFormat.Aac -> {
                    mFormatID = kAudioFormatMPEG4AAC
                    // The object type, from the AudioSpecificConfig's first five bits (2: AAC-LC).
                    mFormatFlags = ((format.config.firstOrNull()?.toInt() ?: 0x10) shr 3 and 0x1F).toUInt()
                    mFramesPerPacket = AAC_FRAME_SAMPLES.toUInt()
                }
                is AudioFormat.Opus -> {
                    mFormatID = kAudioFormatOpus
                    mFramesPerPacket = OPUS_FRAME_SAMPLES.toUInt()
                }
            }
        }
        val queue = alloc<AudioQueueRefVar>()
        val freeWhenPlayed = staticCFunction { _: COpaquePointer?, q: AudioQueueRef?, b: AudioQueueBufferRef? ->
            AudioQueueFreeBuffer(q, b)
            Unit
        }
        if (AudioQueueNewOutput(description.ptr, freeWhenPlayed, null, null, null, 0u, queue.ptr) != 0) return null
        queue.value?.also { AudioQueueStart(it, null) }
    }

    fun close() {
        queue?.let { AudioQueueDispose(it, true) }
        queue = null
        queueFormat = null
    }

    private companion object {
        const val AAC_FRAME_SAMPLES = 1024
        const val OPUS_FRAME_SAMPLES = 960 // 20 ms, what cameras send
    }
}
