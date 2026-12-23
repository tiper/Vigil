package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.isParameterSet
import io.github.tiper.vigil.video.sps
import io.github.tiper.vigil.video.typeOf
import kotlin.io.encoding.Base64

/** The first video track of a session description that Vigil decodes: H.264 or H.265. */
internal class VideoTrack(val control: String?, val codec: VideoCodec, val parameterSets: List<ByteArray>) {
    val sps: ByteArray? get() = parameterSets.firstOrNull { codec.typeOf(it) == codec.sps }

    companion object {
        /** `null` if the description has no H.264 or H.265 video. */
        fun fromSdp(sdp: String): VideoTrack? {
            for (lines in mediaSections(sdp).filter { it.first().startsWith("m=video") }) {
                val payloadType = lines.first().split(' ').getOrNull(3)?.toIntOrNull() ?: continue
                val encoding = lines.firstOrNull { it.startsWith("a=rtpmap:$payloadType ", ignoreCase = true) }
                    ?.substringAfter(' ')?.substringBefore('/')?.uppercase()
                val codec = when (encoding) {
                    "H264" -> VideoCodec.H264
                    "H265", "HEVC" -> VideoCodec.H265
                    else -> continue
                }
                val control = sdpControl(lines)
                val fmtp = lines.firstOrNull { it.startsWith("a=fmtp:$payloadType ") }.orEmpty()
                // H.264 lists its sets together; H.265 gives each kind its own parameter.
                val names = if (codec == VideoCodec.H264) listOf("sprop-parameter-sets") else listOf("sprop-vps", "sprop-sps", "sprop-pps")
                val parameterSets = names.flatMap { name ->
                    Regex("$name=([^;\\s]+)").find(fmtp)?.groupValues?.get(1)?.split(',').orEmpty()
                        .mapNotNull { runCatching { Base64.decode(it) }.getOrNull()?.takeIf(ByteArray::isNotEmpty) }
                }.filter(codec::isParameterSet)
                return VideoTrack(control, codec, parameterSets)
            }
            return null
        }
    }
}

/** Each `m=` section of [sdp], as its trimmed lines. */
internal fun mediaSections(sdp: String): List<List<String>> =
    sdp.split(Regex("\r?\n(?=m=)")).filter { it.startsWith("m=") }.map { section -> section.lines().map { it.trim() } }

/** The `a=control` of a section from [mediaSections]. */
internal fun sdpControl(lines: List<String>): String? =
    lines.firstOrNull { it.startsWith("a=control:") }?.substringAfter("a=control:")

/** The encoding of the first video track, e.g. "H265", or `null` without video. */
internal fun videoCodec(sdp: String): String? {
    val media = sdp.lines().map { it.trim() }.firstOrNull { it.startsWith("m=video") } ?: return null
    val payloadType = media.split(' ').getOrNull(3)?.toIntOrNull() ?: return null
    if (payloadType == 26) return "JPEG" // static payload type, no rtpmap needed
    return Regex("a=rtpmap:$payloadType ([^/\\s]+)", RegexOption.IGNORE_CASE).find(sdp)?.groupValues?.get(1)?.uppercase()
}
