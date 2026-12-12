package io.github.tiper.vigil.domain.model

/** A stream found on a camera, ready to save. */
data class DetectedStream(
    val source: StreamSource,
    /** The ONVIF profile's name, or the brand whose address matched; `null` if the camera didn't say. */
    val name: String?,
    /** Whether grids can show it in place of its channel's first stream: a smaller one, not known to play badly. */
    val isSubStream: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val onvif: OnvifBinding? = null,
    /** Which of a recorder's channels it shows; `null` for a camera with only one. */
    val channel: String? = null,
    /** The sign-in the camera gave with the stream's address, for a user who typed none. */
    val credentials: Credentials? = null,
    /** How it did when tried; `null` for one nobody tried, such as one there was no time left for. */
    val trial: StreamTrial? = null,
)

/** [this] split by channel, each main stream first; a camera's streams make one channel. */
fun List<DetectedStream>.byChannel(): List<List<DetectedStream>> = groupBy { it.channel }.values.toList()

/**
 * The streams of [this] device's profiles, channel by channel, each channel's biggest first:
 * over RTSP, or as snapshots where it [playsRtsp] not. Profiles whose video Vigil can't play, such
 * as Motion JPEG over RTSP, are left out of a channel that has one it can, and are snapshots otherwise.
 */
fun OnvifDevice.streams(playsRtsp: Boolean): List<DetectedStream> {
    val playable = profiles.filter { it.rtspUrl != null && it.isVideoPlayable }.map { it.videoSource }.toSet()
    val usable = profiles.filter { it.isVideoPlayable || !playsRtsp || it.videoSource !in playable }
    val channels = usable.map { it.videoSource }.distinct()
    val streams = usable
        .sortedWith(compareBy({ channels.indexOf(it.videoSource) }, { -(it.width ?: 0) * (it.height ?: 0) }))
        .mapNotNull { profile ->
            val rtspUrl = profile.rtspUrl?.takeIf { profile.isVideoPlayable && (playsRtsp || profile.snapshotUrl == null) }
            val source = rtspUrl?.let(StreamSource::Rtsp) ?: profile.snapshotUrl?.let(StreamSource::Snapshot) ?: return@mapNotNull null
            DetectedStream(
                source = source,
                name = profile.name,
                width = profile.width,
                height = profile.height,
                onvif = OnvifBinding(deviceServiceUrl, profile.token, profile.supportsPtz),
                channel = profile.videoSource.takeIf { channels.size > 1 },
                credentials = profile.credentials,
            )
        }
    // Every stream after the first of its channel is a smaller one.
    return streams.mapIndexed { index, stream -> stream.copy(isSubStream = index > 0 && streams[index - 1].channel == stream.channel) }
}

/** What looking for a camera's streams found. */
sealed interface StreamDetection {
    /**
     * @param streams best first: the main stream, then smaller ones.
     * @param camera what the camera calls itself, if it said.
     * @param model the same, as its parts.
     */
    data class Found(val streams: List<DetectedStream>, val camera: String? = null, val model: CameraModel? = null) : StreamDetection

    data object WrongCredentials : StreamDetection

    /**
     * @param failure why: [FeedFailure.Refused], [FeedFailure.UnknownHost] or [FeedFailure.Unreachable].
     * @param network the camera's network, as [otherNetwork] words it, when this device isn't on it.
     */
    data class Unreachable(val reason: String, val failure: FeedFailure = FeedFailure.Unreachable, val network: String? = null) : StreamDetection

    /** The camera streams video Vigil can't play yet, such as H.265. */
    data class UnsupportedCodec(val codec: String) : StreamDetection

    /**
     * The camera answered and turned Vigil away, so nothing else was asked of it: [failure] is
     * [FeedFailure.NotAllowed] or [FeedFailure.Busy].
     */
    data class TurnedAway(val failure: FeedFailure) : StreamDetection

    /**
     * The camera answered, but not at any address Vigil knows.
     *
     * @param model what it says it is, if it said.
     */
    data class NotFound(val model: CameraModel? = null) : StreamDetection
}

/** What an RTSP address offers. */
sealed interface RtspProbeResult {
    /** Video encoded as [codec] ("H264", "H265", …). */
    data class Video(val codec: String, val width: Int?, val height: Int?) : RtspProbeResult {
        val isPlayable: Boolean get() = codec == "H264" || codec == "H265"
    }

    data object Unauthorized : RtspProbeResult

    /** The camera knows the user but won't let them watch, or has locked them out for a while. */
    data object Forbidden : RtspProbeResult

    /** The camera can't take another viewer now. */
    data object Busy : RtspProbeResult

    data object NotFound : RtspProbeResult

    /** As [StreamDetection.Unreachable]. */
    data class Unreachable(val reason: String, val failure: FeedFailure = FeedFailure.Unreachable, val network: String? = null) : RtspProbeResult
}
