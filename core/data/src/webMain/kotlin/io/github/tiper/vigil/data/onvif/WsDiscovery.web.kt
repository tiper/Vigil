package io.github.tiper.vigil.data.onvif

import kotlin.time.Duration

internal actual val wsDiscoverySupported: Boolean = false

internal actual suspend fun multicastProbe(probe: ByteArray, group: String, port: Int, timeout: Duration): List<Pair<String, ByteArray>> = emptyList()

internal actual suspend fun unicastProbe(probe: ByteArray, hosts: List<String>, port: Int, timeout: Duration): List<Pair<String, ByteArray>> = emptyList()

internal actual suspend fun joinedMulticastProbe(probe: ByteArray, group: String, port: Int, timeout: Duration): List<Pair<String, ByteArray>> = emptyList()
