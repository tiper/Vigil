package io.github.tiper.vigil.domain.model

/**
 * Whether motion can be spotted on a camera: by its own events, or by Vigil in its pictures, which
 * from a video stream takes [decodesVideo].
 */
fun canSpotMotion(hasEvents: Boolean, isVideo: Boolean, decodesVideo: Boolean): Boolean = hasEvents || !isVideo || decodesVideo

/** [canSpotMotion] for a saved camera; its own events come over ONVIF. */
fun Camera.canSpotMotion(decodesVideo: Boolean): Boolean =
    canSpotMotion(hasEvents = onvif != null, isVideo = source is StreamSource.Rtsp, decodesVideo = decodesVideo)
