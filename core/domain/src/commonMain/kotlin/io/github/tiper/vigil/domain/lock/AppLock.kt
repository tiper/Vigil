package io.github.tiper.vigil.domain.lock

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.repository.AppLockRepository
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

        /** The device won't open the stored PIN just now. It isn't a try. */
        data object Unreadable : Attempt
    }

    private val _state = MutableStateFlow(State.Checking)
    val state: StateFlow<State> = _state.asStateFlow()

    val isEnabled: Flow<Boolean> get() = repository.observeEnabled()

    /** Each time the lock is turned on, so what was shown without it can be taken away; not for one already on at the start. */
    val turnedOn: Flow<Unit> get() = isEnabled.distinctUntilChanged().drop(1).filter { it }.map { }

    private var hiddenAt: TimeMark? = null
    /** `null` until read. */
    private var failures: Int? = null
    private var waitUntil: TimeMark? = null
    private val checking = Mutex()

    /** Settles the first [state]; later calls do nothing. */
    suspend fun start() {
        if (_state.value != State.Checking) return
        val locked = isEnabled.first()
        _state.value = if (locked) State.Locked else State.Unlocked
        // Read now, so that a wait left over from last time runs from here and not from the first try.
        if (locked) checking.withLock { failures() }
    }

    /** What's left of a wait, if there is one. */
    suspend fun waiting(): Attempt.Wait? = checking.withLock { waitUntil?.let { -it.elapsedNow() }?.takeIf { it.isPositive() }?.let { Attempt.Wait(it) } }

    /** Opens Vigil should it turn out there's no PIN, when it was locked only because the device wouldn't say. */
    suspend fun openWithoutPin() {
        isEnabled.collect { if (!it) _state.compareAndSet(State.Locked, State.Unlocked) }
    }

    /** Vigil went out of sight (another app, the home screen, a locked phone). */
    fun onHidden() {
        if (hiddenAt == null) hiddenAt = time.markNow()
    }

    /** Something of Vigil's own was covering it until now, so it has been in sight all along: the wait starts here. */
    fun onCovered() {
        if (hiddenAt != null) hiddenAt = time.markNow()
    }

    /** Vigil is back in sight. */
    suspend fun onShown() {
        val hidden = hiddenAt ?: return
        hiddenAt = null
        if (_state.value == State.Unlocked && hidden.elapsedNow() >= GRACE && isEnabled.first()) _state.value = State.Locked
    }

    suspend fun unlock(pin: String): Attempt = check(pin).also { if (it == Attempt.Unlocked) _state.value = State.Unlocked }

    /** The same few tries whatever the PIN is asked for, or settings would be the place to guess it. One at a time, so that each guess costs one. */
    private suspend fun check(pin: String): Attempt = checking.withLock {
        // A count the device won't tell is taken for all but the last try.
        val before = failures() ?: (MAX_ATTEMPTS - 1)
        waitUntil?.let { until ->
            val left = -until.elapsedNow()
            if (left.isPositive()) return Attempt.Wait(left)
            waitUntil = null
        }
        // Nothing is written either: on Android that could replace a key that's only out of reach for now.
        if (!repository.canRead()) return Attempt.Unreadable
        // Counted before it's looked at: closing Vigil at the right moment mustn't win a try.
        val count = before % MAX_ATTEMPTS + 1
        remember(count)
        if (repository.matches(pin)) {
            remember(0)
            return Attempt.Unlocked
        }
        if (count < MAX_ATTEMPTS) return Attempt.WrongPin(MAX_ATTEMPTS - count)
        waitUntil = time.markNow() + LOCKOUT
        return Attempt.Wait(LOCKOUT)
    }

    private suspend fun failures(): Int? = failures ?: repository.failures()?.also { count ->
        failures = count
        // Closed while it was waiting: the wait starts over.
        if (count >= MAX_ATTEMPTS) waitUntil = time.markNow() + LOCKOUT
    }

    /** Where this can't be stored, as on a full disk, it counts until Vigil closes: the owner still has to get in. */
    private suspend fun remember(count: Int) {
        if (failures == count) return
        failures = count
        catching { repository.setFailures(count) }
    }

    /** The device itself confirmed it's the owner: fingerprint, face, or its own screen lock. */
    suspend fun unlockedByDevice() {
        _state.value = State.Unlocked
        checking.withLock {
            failures()
            remember(0)
            waitUntil = null
        }
    }

    /**
     * Turns the lock on, or changes its PIN. That takes the [current] one, or whoever is handed an
     * open Vigil could lock its owner out, unless the device has just confirmed that this is the owner.
     *
     * @return [Attempt.Unlocked] once it's done; anything else leaves the lock as it was.
     */
    suspend fun setPin(pin: String, current: String = "", confirmedByDevice: Boolean = false): Attempt {
        require(isValidPin(pin))
        val allowed = if (confirmedByDevice || !isEnabled.first()) Attempt.Unlocked else check(current)
        if (allowed == Attempt.Unlocked) repository.setPin(pin)
        return allowed
    }

    /** @return [Attempt.Unlocked] once it's off; anything else leaves the lock on. */
    suspend fun turnOff(pin: String): Attempt = check(pin).also { if (it == Attempt.Unlocked) repository.setPin(null) }

    companion object {
        val GRACE: Duration = 30.seconds
        val LOCKOUT: Duration = 30.seconds
        const val MAX_ATTEMPTS = 5
        val PIN_LENGTH = 4..8

        fun isValidPin(pin: String): Boolean = pin.length in PIN_LENGTH && pin.all { it in '0'..'9' }
    }
}
