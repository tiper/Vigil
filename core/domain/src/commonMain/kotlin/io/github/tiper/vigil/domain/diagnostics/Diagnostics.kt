package io.github.tiper.vigil.domain.diagnostics

import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * What Vigil notes about itself: steps leading up to a problem, and problems it got past. The
 * latest stay in memory, for a log the user can copy and for the report of a crash.
 */
object Diagnostics {
    private const val KEPT = 400
    private val lines = MutableStateFlow(emptyList<String>())

    /** The latest notes and problems, oldest first, for the user to send. Kept in memory only. */
    val recent: List<String> get() = lines.value

    fun note(category: String, message: String) {
        keep("$category: $message")
    }

    fun problem(error: Throwable, category: String) {
        keep("$category PROBLEM: ${error::class.simpleName}: ${error.message}" + (error.cause?.let { " (cause ${it::class.simpleName}: ${it.message})" } ?: ""))
    }

    /** Every line loses its sign-ins and home folders here, as they can come in any message, an error's too. */
    private fun keep(line: String) {
        val stamped = "${Clock.System.now().timeOfDay()} ${withoutHomes(withoutSignIns(line))}"
        lines.update { (it + stamped).takeLast(KEPT) }
    }
}
