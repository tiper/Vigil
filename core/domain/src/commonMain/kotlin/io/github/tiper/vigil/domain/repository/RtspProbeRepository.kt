package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamTrial

interface RtspProbeRepository {
    /** Browsers can't open the connections RTSP needs. */
    val isSupported: Boolean

    /** Whether this app can show RTSP video at all: browsers need the relay for it. */
    val isPlayable: Boolean

    /** What [url] says it streams, without playing it. */
    suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult

    /**
     * Plays [url] for a few seconds, on one connection that's closed before this returns, to see
     * what really comes. `null` where that can't be told.
     */
    suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial? = null
}
