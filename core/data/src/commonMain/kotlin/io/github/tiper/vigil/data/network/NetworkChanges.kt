package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.PlatformContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest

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
 * for them.
 */
internal fun addressChanges(every: Duration = 2.seconds, addresses: () -> List<String> = ::deviceAddresses): NetworkChanges =
    addressChanges(ticks(every), addresses)

/**
 * Times to look at the addresses: at each of the platform's [updates], again after each of [again]
 * in case the new address comes a moment after the word, and every [backstop] for a change it never
 * speaks of, such as a new address on the same Wi-Fi.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun checksAround(updates: Flow<Unit>, again: List<Duration> = listOf(2.seconds, 5.seconds), backstop: Duration = 30.seconds): Flow<Unit> =
    merge(
        updates.transformLatest {
            emit(Unit)
            var waited = Duration.ZERO
            for (after in again) {
                delay(after - waited)
                waited = after
                emit(Unit)
            }
        },
        ticks(backstop),
    )

private fun ticks(every: Duration) = flow { while (true) { delay(every); emit(Unit) } }

/**
 * Changes of this device's [addresses], looked at on each of [checks]: a new address is a new
 * network. Losing them all isn't, as there's nothing to connect on until the next one.
 */
internal fun addressChanges(checks: Flow<Unit>, addresses: () -> List<String> = ::deviceAddresses): NetworkChanges = NetworkChanges {
    flow {
        var last = addresses().toSet()
        checks.collect {
            val now = addresses().toSet()
            if (now != last && now.isNotEmpty()) emit(Unit)
            last = now
        }
    }
}
