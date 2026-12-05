package io.github.tiper.vigil.domain.repository

import kotlinx.coroutines.flow.Flow

/** The PIN that keeps Vigil locked, kept so that it can be checked but not read back. */
interface AppLockRepository {
    /** Whether a PIN is set. */
    fun observeEnabled(): Flow<Boolean>

    /** Sets the PIN; `null` removes it, turning the lock off. */
    suspend fun setPin(pin: String?)

    suspend fun matches(pin: String): Boolean
}
