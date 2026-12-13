package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.ReturnBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class ReturnBudgetTest {
    private val budget = ReturnBudget(most = 3, within = 30.minutes)
    private val minute = 60_000L

    @Test
    fun opensTheFirstTime() {
        assertEquals(listOf(1_000L), budget.spend(emptyList(), 1_000L))
    }

    @Test
    fun stopsAfterThreeTimesInHalfAnHour() {
        val now = 100 * minute
        assertNull(budget.spend(listOf(now - 20 * minute, now - 10 * minute, now - minute), now))
    }

    @Test
    fun opensAgainOnceTheOldestIsLongEnoughAgo() {
        val now = 100 * minute
        assertEquals(listOf(now - 10 * minute, now - minute, now), budget.spend(listOf(now - 31 * minute, now - 10 * minute, now - minute), now))
    }

    @Test
    fun forgetsTimesFromAClockThatWasPutBack() {
        val now = 100 * minute
        assertEquals(listOf(now), budget.spend(listOf(now + minute, now + 2 * minute, now + 3 * minute), now))
    }
}
