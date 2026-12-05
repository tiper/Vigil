package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.RtspProbeResult

interface RtspProbeRepository {
    /** Browsers can't open the connections RTSP needs. */
    val isSupported: Boolean

    /** Whether this app can show RTSP video at all: browsers need the relay for it. */
    val isPlayable: Boolean

    suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult
}
