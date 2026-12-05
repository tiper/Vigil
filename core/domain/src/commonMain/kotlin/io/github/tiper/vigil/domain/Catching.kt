package io.github.tiper.vigil.domain

import kotlinx.coroutines.CancellationException

/** [runCatching] for code that suspends, where cancellation has to go through. */
inline fun <T> catching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
