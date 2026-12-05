package io.github.tiper.vigil.data.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ReconnectionTest {
    @Test
    fun aCameraThatKeepsFailingIsAskedLessOften() {
        val reconnection = Reconnection(1.seconds, 5.seconds)
        assertEquals(listOf(1, 2, 4, 5, 5).map { it.seconds }, List(5) { reconnection.next() })
    }

    @Test
    fun aConnectionThatLastedIsTriedAgainAtOnceThenAsBefore() {
        val reconnection = Reconnection(1.seconds, 5.seconds)
        repeat(3) { reconnection.next() }
        reconnection.lasted()
        assertEquals(listOf(Duration.ZERO, 1.seconds, 2.seconds), List(3) { reconnection.next() })
    }

    @Test
    fun beingAskedStartsOver() {
        val reconnection = Reconnection(1.seconds, 5.seconds)
        repeat(3) { reconnection.next() }
        reconnection.startOver()
        assertEquals(1.seconds, reconnection.next())
    }

    @Test
    fun startingOverForgetsThatTheConnectionLasted() {
        val reconnection = Reconnection(1.seconds, 5.seconds)
        reconnection.lasted()
        reconnection.startOver()
        assertEquals(1.seconds, reconnection.next())
    }
}
