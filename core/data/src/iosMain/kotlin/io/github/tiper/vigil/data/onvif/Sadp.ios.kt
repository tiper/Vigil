package io.github.tiper.vigil.data.onvif

import kotlin.time.Duration

/** Only the replies sent back to the sender: joining a multicast group isn't offered here. */
internal actual suspend fun sadpProbe(probe: ByteArray, timeout: Duration): List<Pair<String, ByteArray>> =
    multicastProbe(probe, Sadp.GROUP, Sadp.PORT, timeout)
