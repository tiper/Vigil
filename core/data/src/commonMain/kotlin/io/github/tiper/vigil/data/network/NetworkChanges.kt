package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.PlatformContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow

/**
 * When this device moves to another network: onto one after none, from Wi-Fi to mobile data, or
 * through a VPN that comes up. Connections made before may be on the network it left, and
 * cameras that couldn't be reached may be reachable now.
 */
internal fun interface NetworkChanges {
    /** One item each time, none for the network it's on when collected. */
    fun changes(): Flow<Unit>

    companion object {
        /** Where the platform won't say. */
        val None = NetworkChanges { emptyFlow() }
    }
}

internal expect fun networkChanges(context: PlatformContext): NetworkChanges

/**
 * Changes of this device's [addresses], looked at [every] so often, where the platform has no word
 * for them: a new address is a new network. Losing them all isn't, as there's nothing to connect
 * on until the next one.
 */
internal fun addressChanges(every: Duration = 2.seconds, addresses: () -> List<String> = ::deviceAddresses): NetworkChanges = NetworkChanges {
    flow {
        var last = addresses().toSet()
        while (true) {
            delay(every)
            val now = addresses().toSet()
            if (now != last && now.isNotEmpty()) emit(Unit)
            last = now
        }
    }
}
