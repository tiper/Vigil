package io.github.tiper.vigil.data.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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

    @Test
    fun addressesAreLookedAtOnlyWhenThePlatformSaysSomethingChanged() = runTest {
        var addresses = listOf("192.0.2.20/24")
        val checks = Channel<Unit>(Channel.UNLIMITED)
        var changes = 0
        backgroundScope.launch { addressChanges(checks.receiveAsFlow()) { addresses }.changes().collect { changes++ } }
        // The first word, for the network it's on, and another for something other than its addresses.
        checks.send(Unit)
        checks.send(Unit)
        runCurrent()
        // A new address isn't seen until the platform next says so.
        addresses = listOf("198.51.100.7/24")
        advanceTimeBy(10.seconds)
        assertEquals(0, changes)
        checks.send(Unit)
        runCurrent()
        assertEquals(1, changes)
        // Off every network, then back on the same one: that's a move too.
        addresses = emptyList()
        checks.send(Unit)
        runCurrent()
        addresses = listOf("198.51.100.7/24")
        checks.send(Unit)
        runCurrent()
        assertEquals(2, changes)
    }

    @Test
    fun anAddressThatComesJustAfterThePlatformsWordIsStillAMove() = runTest {
        var addresses = listOf("192.0.2.20/24")
        val updates = Channel<Unit>(Channel.UNLIMITED)
        val changes = mutableListOf<Long>()
        backgroundScope.launch { addressChanges(checksAround(updates.receiveAsFlow())) { addresses }.changes().collect { changes += testScheduler.currentTime } }
        runCurrent()
        // Wi-Fi goes: the word comes at once, the mobile data address a second later.
        addresses = emptyList()
        updates.send(Unit)
        advanceTimeBy(1.seconds)
        addresses = listOf("198.51.100.7/24")
        advanceTimeBy(1.5.seconds)
        assertEquals(listOf(2_000L), changes)
    }

    @Test
    fun aNewAddressThePlatformNeverSpeaksOfIsFoundWithinHalfAMinute() = runTest {
        var addresses = listOf("192.0.2.20/24")
        val changes = mutableListOf<Long>()
        backgroundScope.launch { addressChanges(checksAround(Channel<Unit>().receiveAsFlow())) { addresses }.changes().collect { changes += testScheduler.currentTime } }
        advanceTimeBy(1.seconds)
        // The same Wi-Fi hands out another address.
        addresses = listOf("192.0.2.21/24")
        advanceTimeBy(29.5.seconds)
        assertEquals(listOf(30_000L), changes)
    }
}
