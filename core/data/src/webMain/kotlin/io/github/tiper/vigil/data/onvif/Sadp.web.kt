package io.github.tiper.vigil.data.onvif

import kotlin.time.Duration

internal actual suspend fun sadpProbe(probe: ByteArray, timeout: Duration): List<Pair<String, ByteArray>> = emptyList()
