package io.github.tiper.vigil.domain.lock

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.repository.AppLockRepository
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * Keeps Vigil behind a PIN once the user sets one: locked when it starts, and again when it comes
 * back after more than [GRACE] out of sight. Too many wrong PINs make it wait [LOCKOUT].
 */
@SingleIn(AppScope::class)
class AppLock internal constructor(private val repository: AppLockRepository, private val time: TimeSource) {

    @Inject
    constructor(repository: AppLockRepository) : this(repository, TimeSource.Monotonic)

    enum class State {
        /** Not known yet: show nothing. */
        Checking,
        Locked,
        Unlocked,
    }

    sealed interface Attempt {
        data object Unlocked : Attempt
        data class WrongPin(val attemptsLeft: Int) : Attempt
        data class Wait(val duration: Duration) : Attempt
    }

    private val _state = MutableStateFlow(State.Checking)
    val state: StateFlow<State> = _state.asStateFlow()

    val isEnabled: Flow<Boolean> get() = repository.observeEnabled()

    private var hiddenAt: TimeMark? = null
    private var failures = 0
    private var waitUntil: TimeMark? = null

    /** Settles the first [state]; later calls do nothing. */
    suspend fun start() {
        if (_state.value == State.Checking) _state.value = if (isEnabled.first()) State.Locked else State.Unlocked
    }

    /** Vigil went out of sight (another app, the home screen, a locked phone). */
    fun onHidden() {
        if (hiddenAt == null) hiddenAt = time.markNow()
    }

    /** Vigil is back in sight. */
    suspend fun onShown() {
        val hidden = hiddenAt ?: return
        hiddenAt = null
        if (_state.value == State.Unlocked && hidden.elapsedNow() >= GRACE && isEnabled.first()) _state.value = State.Locked
    }

    suspend fun unlock(pin: String): Attempt {
        waitUntil?.let { until ->
            val left = -until.elapsedNow()
            if (left.isPositive()) return Attempt.Wait(left)
            waitUntil = null
        }
        if (repository.matches(pin)) {
            failures = 0
            _state.value = State.Unlocked
            return Attempt.Unlocked
        }
        failures++
        if (failures < MAX_ATTEMPTS) return Attempt.WrongPin(MAX_ATTEMPTS - failures)
        failures = 0
        waitUntil = time.markNow() + LOCKOUT
        return Attempt.Wait(LOCKOUT)
    }

    /** The device itself confirmed it's the owner: fingerprint, face, or its own screen lock. */
    fun unlockedByDevice() {
        failures = 0
        _state.value = State.Unlocked
    }

    /** Turns the lock on, or changes the PIN once it's unlocked. */
    suspend fun setPin(pin: String) {
        require(isValidPin(pin))
        repository.setPin(pin)
    }

    /** @return `false` if [pin] is wrong, which leaves the lock on. */
    suspend fun turnOff(pin: String): Boolean {
        if (!repository.matches(pin)) return false
        repository.setPin(null)
        return true
    }

    companion object {
        val GRACE: Duration = 30.seconds
        val LOCKOUT: Duration = 30.seconds
        const val MAX_ATTEMPTS = 5
        val PIN_LENGTH = 4..8

        fun isValidPin(pin: String): Boolean = pin.length in PIN_LENGTH && pin.all { it in '0'..'9' }
    }
}
