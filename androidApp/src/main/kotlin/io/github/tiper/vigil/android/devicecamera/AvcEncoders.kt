package io.github.tiper.vigil.android.devicecamera

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import io.github.tiper.vigil.ui.feed.isHardware
import java.io.IOException

/** One of the device's H.264 encoders. */
internal data class AvcEncoder(
    val name: String,
    /**
     * Whether it runs on the processor, as Android's own does, so that pictures have to be drawn
     * again for it; see [PictureRedrawer]. That one guesses how the camera lays its pictures out in
     * memory. On a Huawei Y7 it guessed wrong: yellow came out blue, at 1080p under a green stripe.
     */
    val software: Boolean,
    /** Whether it's a software one on a device whose chip has its own. */
    val standsIn: Boolean = false,
)

/** An [encoder] that could be had, and the [others] to go on to should it not start. */
internal class OpenedEncoder<T>(val codec: T, val encoder: AvcEncoder, val others: List<AvcEncoder>)

/** What the device's H.264 encoders are, without making one. */
internal fun avcEncoderInfos(): List<MediaCodecInfo> =
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { info -> info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }

/** The device's H.264 encoders in the order to try them. */
internal fun encodersToTry(): List<AvcEncoder> = chipFirst(avcEncoderInfos().map { AvcEncoder(it.name, software = !it.isHardware) })

/** The chip's before software ones, whatever order the phone lists them in. */
internal fun chipFirst(encoders: List<AvcEncoder>): List<AvcEncoder> {
    val hasChip = encoders.any { !it.software }
    return encoders.sortedBy { it.software }.map { it.copy(standsIn = it.software && hasChip) }
}

/**
 * The first of [encoders] that can be had. They're asked for by name because Android 8's
 * [MediaCodec.createEncoderByType] quietly gives a software one while the chip's is refused;
 * asked by name, it first tries to make room by taking a codec from an app that matters less right now.
 *
 * @throws IOException when there's none to be had.
 */
internal fun openAvcEncoder(encoders: List<AvcEncoder>): OpenedEncoder<MediaCodec> {
    val opened = openFirst(encoders, onRefused = { encoder, e -> Log.w(TAG, "${encoder.name} can't be had", e) }, open = MediaCodec::createByCodecName)
    Log.i(TAG, "Encoding with ${opened.encoder.name}" + if (opened.encoder.standsIn) ", as the chip's encoder can't be used" else "")
    return opened
}

/** The first of [encoders] that [open]s. */
internal fun <T> openFirst(encoders: List<AvcEncoder>, onRefused: (AvcEncoder, Exception) -> Unit, open: (String) -> T): OpenedEncoder<T> {
    var last: Exception? = null
    encoders.forEachIndexed { index, encoder ->
        try {
            return OpenedEncoder(open(encoder.name), encoder, others = encoders.drop(index + 1))
        } catch (e: Exception) { // An IOException, or a CodecException, as when other apps leave the chip no room.
            onRefused(encoder, e)
            last = e
        }
    }
    throw IOException("No H.264 encoder to be had", last)
}

private const val TAG = "VigilCamera"
