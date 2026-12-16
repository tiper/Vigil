package io.github.tiper.vigil.domain.repository

import kotlinx.coroutines.flow.Flow

/** The PIN that keeps Vigil locked, kept so that it can be checked but not read back. */
interface AppLockRepository {
    /** Whether a PIN is set. */
    fun observeEnabled(): Flow<Boolean>

    /** Sets the PIN; `null` removes it, turning the lock off. */
    suspend fun setPin(pin: String?)

    /** Whether the device opens what it has, or has none: where it doesn't, no PIN could match. */
    suspend fun canRead(): Boolean

    suspend fun matches(pin: String): Boolean

    /** How many wrong PINs in a row there have been, which closing Vigil mustn't wipe; `null` where the device won't say. */
    suspend fun failures(): Int?

    suspend fun setFailures(count: Int)
}
