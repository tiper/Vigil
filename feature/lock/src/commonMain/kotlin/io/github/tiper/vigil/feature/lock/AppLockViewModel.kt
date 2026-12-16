package io.github.tiper.vigil.feature.lock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.lock.AppLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The lock in front of the app: whether it's showing, and the PIN being typed into it. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class AppLockViewModel(private val lock: AppLock) : ViewModel() {

    val lockState: StateFlow<AppLock.State> = lock.state

    private val _entry = MutableStateFlow(PinEntry())
    val entry: StateFlow<PinEntry> = _entry.asStateFlow()

    init {
        viewModelScope.launch {
            lock.start()
            launch { lock.waiting()?.let { waitOut(it) } }
            lock.openWithoutPin()
        }
    }

    fun onHidden() = lock.onHidden()

    fun onShown() {
        viewModelScope.launch { lock.onShown() }
    }

    fun updatePin(pin: String) = _entry.update { it.copy(pin = pin.filter { c -> c in '0'..'9' }.take(AppLock.PIN_LENGTH.last), problem = null) }

    fun unlock() {
        val pin = _entry.value.pin
        if (pin.isEmpty() || _entry.value.isChecking) return
        _entry.update { it.copy(isChecking = true) }
        viewModelScope.launch {
            val attempt = lock.unlock(pin)
            if (attempt is AppLock.Attempt.Wait) waitOut(attempt) else _entry.value = PinEntry(problem = attempt.takeIf { it != AppLock.Attempt.Unlocked })
        }
    }

    /** Says so until it's over, and not a moment longer. */
    private suspend fun waitOut(wait: AppLock.Attempt.Wait) {
        _entry.value = PinEntry(problem = wait)
        delay(wait.duration)
        _entry.update { if (it.problem === wait) it.copy(problem = null) else it }
    }

    fun unlockedByDevice() {
        viewModelScope.launch { lock.unlockedByDevice() }
        _entry.value = PinEntry()
    }

    data class PinEntry(val pin: String = "", val isChecking: Boolean = false, val problem: AppLock.Attempt? = null)
}
