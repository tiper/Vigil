package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.video.AudioFormat
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.AudioToolbox.AudioConverterDispose
import platform.AudioToolbox.AudioConverterFillComplexBuffer
import platform.AudioToolbox.AudioConverterNew
import platform.AudioToolbox.AudioConverterRef
import platform.AudioToolbox.AudioConverterRefVar
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.AudioStreamPacketDescription
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.CoreAudioTypes.kAudioFormatOpus
import platform.CoreAudioTypes.kLinearPCMFormatFlagIsPacked
import platform.CoreAudioTypes.kLinearPCMFormatFlagIsSignedInteger
import platform.darwin.OSStatus

actual val platformSoundDecoder: SoundDecoder = object : SoundDecoder {
    override val isAvailable = true

    override fun open(): SoundDecoder.Decoding = ConvertedSound()
}

/**
 * Decodes AAC and Opus with an Audio Converter, a packet at a time: the Audio Queue that plays
 * them decodes inside itself and gives nothing back.
 */
@OptIn(ExperimentalForeignApi::class)
internal class ConvertedSound : SoundDecoder.Decoding {
    private var converter: AudioConverterRef? = null
    private var converterFormat: AudioFormat.Compressed? = null

    override fun decode(chunk: AudioChunk): AudioChunk? = when (val format = chunk.format) {
        is AudioFormat.Pcm16 -> chunk
        is AudioFormat.Compressed -> {
            if (format != converterFormat) {
                close()
                converter = newConverter(format)
                converterFormat = format
            }
            converter?.let { convert(it, format, chunk.data) }
        }
    }

    private fun newConverter(format: AudioFormat.Compressed): AudioConverterRef? = memScoped {
        val input = alloc<AudioStreamBasicDescription>().apply {
            mSampleRate = format.sampleRate.toDouble()
            mChannelsPerFrame = format.channels.toUInt()
            when (format) {
                is AudioFormat.Aac -> {
                    mFormatID = kAudioFormatMPEG4AAC
                    // The object type, from the AudioSpecificConfig's first five bits (2: AAC-LC).
                    mFormatFlags = ((format.config.firstOrNull()?.toInt() ?: 0x10) shr 3 and 0x1F).toUInt()
                    mFramesPerPacket = 1024u
                }
                is AudioFormat.Opus -> {
                    mFormatID = kAudioFormatOpus
                    mFramesPerPacket = 960u
                }
            }
        }
        val output = alloc<AudioStreamBasicDescription>().apply {
            mSampleRate = format.sampleRate.toDouble()
            mChannelsPerFrame = format.channels.toUInt()
            mFormatID = kAudioFormatLinearPCM
            mFormatFlags = kLinearPCMFormatFlagIsSignedInteger or kLinearPCMFormatFlagIsPacked
            mBitsPerChannel = 16u
            mFramesPerPacket = 1u
            mBytesPerFrame = (2 * format.channels).toUInt()
            mBytesPerPacket = mBytesPerFrame
        }
        val created = alloc<AudioConverterRefVar>()
        if (AudioConverterNew(input.ptr, output.ptr, created.ptr) != 0) return null
        created.value
    }

    private fun convert(converter: AudioConverterRef, format: AudioFormat.Compressed, packet: ByteArray): AudioChunk? {
        val frames = format.samples(packet).takeIf { it > 0 } ?: return null
        val bytesPerFrame = 2 * format.channels
        val pcm = ByteArray(frames * bytesPerFrame)
        val produced = memScoped {
            val description = alloc<AudioStreamPacketDescription>().apply {
                mStartOffset = 0
                mDataByteSize = packet.size.toUInt()
                mVariableFramesInPacket = 0u
            }
            val list = alloc<AudioBufferList>()
            val size = alloc<UIntVar>()
            packet.usePinned { input ->
                pcm.usePinned { out ->
                    list.mNumberBuffers = 1u
                    list.mBuffers[0].mNumberChannels = format.channels.toUInt()
                    list.mBuffers[0].mDataByteSize = pcm.size.toUInt()
                    list.mBuffers[0].mData = out.addressOf(0)
                    size.value = frames.toUInt()
                    val source = StableRef.create(Packet(input.addressOf(0), packet.size, format.channels, description.ptr))
                    val status = try {
                        AudioConverterFillComplexBuffer(converter, supply, source.asCPointer(), size.ptr, list.ptr, null)
                    } finally {
                        source.dispose()
                    }
                    // Running out of input is how each call ends; anything else is a failure.
                    if (status != 0 && status != NO_MORE_INPUT) 0 else size.value.toInt()
                }
            }
        }
        if (produced <= 0) return null
        return AudioChunk(AudioFormat.Pcm16(format.sampleRate, format.channels), pcm.copyOf(produced * bytesPerFrame))
    }

    override fun close() {
        converter?.let { AudioConverterDispose(it) }
        converter = null
        converterFormat = null
    }

    /** The one packet a call hands the converter, the first time it asks. */
    private class Packet(
        val data: COpaquePointer,
        val size: Int,
        val channels: Int,
        val description: CPointer<AudioStreamPacketDescription>,
    ) {
        var given = false
    }

    private companion object {
        /** What [supply] answers once its packet is given, which ends the call. Any value Core Audio doesn't use. */
        const val NO_MORE_INPUT: OSStatus = 0x6E6F6D72 // 'nomr'

        val supply = staticCFunction {
                _: AudioConverterRef?,
                packets: CPointer<UIntVar>?,
                data: CPointer<AudioBufferList>?,
                description: CPointer<CPointerVar<AudioStreamPacketDescription>>?,
                user: COpaquePointer?,
            ->
            val packet = user!!.asStableRef<Packet>().get()
            if (packet.given) {
                packets!!.pointed.value = 0u
                return@staticCFunction NO_MORE_INPUT
            }
            packet.given = true
            packets!!.pointed.value = 1u
            data!!.pointed.mBuffers[0].mData = packet.data
            data.pointed.mBuffers[0].mDataByteSize = packet.size.toUInt()
            data.pointed.mBuffers[0].mNumberChannels = packet.channels.toUInt()
            description?.pointed?.value = packet.description
            0
        }
    }
}
