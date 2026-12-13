package io.github.tiper.vigil.data.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

class NetworkChangesTest {
    @Test
    fun aNewAddressIsAChangeAndLosingAllOfThemIsNot() = runTest {
        var addresses = listOf("192.0.2.20/24")
        val changes = mutableListOf<Long>()
        backgroundScope.launch { addressChanges(every = 2.seconds) { addresses }.changes().collect { changes += testScheduler.currentTime } }
        advanceTimeBy(5.seconds)
        // Off every network: nothing to connect again on.
        addresses = emptyList()
        advanceTimeBy(4.seconds)
        // Back on one, through a VPN as well.
        addresses = listOf("198.51.100.7/24", "10.8.0.2/32")
        advanceTimeBy(4.seconds)
        // The same addresses in another order are the same network.
        addresses = addresses.reversed()
        advanceTimeBy(4.seconds)
        assertEquals(listOf(10_000L), changes)
    }
}
