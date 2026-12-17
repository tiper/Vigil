package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.rtsp.server.RtspServer

/** Where one encoder's stream goes: to its own [server], and to the grids' as well where they have no smaller one. */
internal class StreamOutlet(private val server: RtspServer) {
    /** Kept for [serveToo]: the encoder may have told them by then, and doesn't again. */
    private var sets: Pair<ByteArray, ByteArray>? = null
    private var grids: RtspServer? = null

    /**
     * Gives [grids] this stream too, from any thread, while the encoder runs on the camera's.
     * Viewers there still set up for an earlier start's smaller stream are let go if this one
     * needs another decoder, and come back to it; otherwise they just carry on.
     */
    @Synchronized
    fun serveToo(grids: RtspServer) {
        this.grids = grids
        sets?.let { (sps, pps) -> grids.parameterSets(sps, pps) }
    }

    @Synchronized
    fun parameterSets(sps: ByteArray, pps: ByteArray) {
        sets = sps to pps
        server.parameterSets(sps, pps)
        grids?.parameterSets(sps, pps)
    }

    @Synchronized
    fun videoFrame(nals: List<ByteArray>, timeUs: Long, keyframe: Boolean) {
        server.videoFrame(nals, timeUs, keyframe)
        grids?.videoFrame(nals, timeUs, keyframe)
    }
}
