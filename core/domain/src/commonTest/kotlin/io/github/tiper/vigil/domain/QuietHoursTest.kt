package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.QuietHours
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuietHoursTest {
    @Test
    fun withinADay() {
        val lunch = QuietHours(start = 12 * 60, end = 13 * 60)
        assertTrue(12 * 60 in lunch)
        assertFalse(13 * 60 in lunch)
    }

    @Test
    fun acrossMidnight() {
        val night = QuietHours(start = 22 * 60, end = 7 * 60)
        assertTrue(23 * 60 in night)
        assertTrue(0 in night)
        assertTrue(7 * 60 - 1 in night)
        assertFalse(7 * 60 in night)
        assertFalse(21 * 60 in night)
    }

    @Test
    fun theSameTimeTwiceIsAllDay() = assertTrue(5 in QuietHours(600, 600))
}
