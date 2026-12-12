package io.github.tiper.vigil.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How often Vigil may open itself to get the camera back: [most] times [within] a while, so that a
 * phone that keeps restarting Vigil, short of memory say, isn't interrupted over and over.
 */
class ReturnBudget(private val most: Int = 3, val within: Duration = 30.minutes) {
    /**
     * The times to keep once Vigil opens at [now], or `null` if it opened [most] times already
     * within the while before. Times after [now], from a clock put back, are forgotten.
     */
    fun spend(past: List<Long>, now: Long): List<Long>? {
        val recent = past.filter { it in (now - within.inWholeMilliseconds)..now }
        if (recent.size >= most) return null
        return recent + now
    }
}
