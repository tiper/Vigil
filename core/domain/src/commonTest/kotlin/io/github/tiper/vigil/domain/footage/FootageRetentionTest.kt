package io.github.tiper.vigil.domain.footage

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.expired
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class FootageRetentionTest {
    private val now = Instant.fromEpochSeconds(1_800_000_000)

    /** A two-minute segment that ended [daysAgo] days ago. */
    private fun segment(daysAgo: Int, megabytes: Int, camera: String = "a") =
        FootageSegment(CameraId(camera), now - daysAgo.days - 2.minutes, 2.minutes, megabytes * 1_000_000L)

    @Test
    fun nothingGoesWithinTheLimits() {
        val segments = listOf(segment(3, 400), segment(2, 400), segment(1, 100))
        assertEquals(emptyList(), FootageRetention(maxGigabytes = 1, maxDays = 7).expired(segments, now))
    }

    @Test
    fun theOldestGoFirstUntilItFits() {
        val oldest = segment(3, 400)
        val older = segment(2, 400, camera = "b")
        val segments = listOf(segment(0, 400), older, oldest, segment(1, 400))
        assertEquals(listOf(oldest, older), FootageRetention(maxGigabytes = 1).expired(segments, now))
    }

    @Test
    fun whatIsOlderThanTheDaysKeptGoes() {
        val old = segment(8, 1)
        val segments = listOf(old, segment(6, 1), segment(0, 1))
        assertEquals(listOf(old), FootageRetention(maxGigabytes = 1, maxDays = 7).expired(segments, now))
    }

    @Test
    fun withNoDaysSetAgeDoesNotMatter() {
        assertEquals(emptyList(), FootageRetention(maxGigabytes = 1).expired(listOf(segment(900, 1)), now))
    }

    @Test
    fun aFullDeviceTakesMoreThanTheLimitsAsk() {
        val oldest = segment(2, 100)
        val older = segment(1, 100)
        val segments = listOf(oldest, older, segment(0, 100))
        assertEquals(listOf(oldest, older), FootageRetention(maxGigabytes = 10).expired(segments, now, shortBy = 150_000_000))
    }
}
