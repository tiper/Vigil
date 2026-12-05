package io.github.tiper.vigil.domain.model

/** What a camera is sending, measured over the last second or so. */
data class StreamStats(
    /** "MJPEG", "JPEG" or "H.264". */
    val codec: String,
    val width: Int?,
    val height: Int?,
    val framesPerSecond: Double,
    val bytesPerSecond: Long,
)
