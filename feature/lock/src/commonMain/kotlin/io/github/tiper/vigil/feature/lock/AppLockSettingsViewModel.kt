package io.github.tiper.vigil.feature.lock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Turns the app lock on and off, and changes its PIN. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class AppLockSettingsViewModel(private val lock: AppLock) : ViewModel() {

    /** `null` until known. */
    val isEnabled: StateFlow<Boolean?> = lock.isEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _form = MutableStateFlow(Form())
    val form: StateFlow<Form> = _form.asStateFlow()

    fun updateNewPin(pin: String) = _form.update { it.copy(newPin = pin.digits(), problem = null, isSaved = false) }

    fun updateRepeatPin(pin: String) = _form.update { it.copy(repeatPin = pin.digits(), problem = null, isSaved = false) }

    fun updateCurrentPin(pin: String) = _form.update { it.copy(currentPin = pin.digits(), problem = null, refusal = null) }

    fun savePin() {
        val form = _form.value
        if (form.isChecking) return
        val problem = when {
            !AppLock.isValidPin(form.newPin) -> Problem.TooShort
            form.newPin != form.repeatPin -> Problem.Mismatch
            else -> null
        }
        if (problem != null) {
            _form.update { it.copy(problem = problem) }
            return
        }
        _form.update { it.copy(isChecking = true) }
        launchCatching(onFailure = ::notSaved) {
            val answer = lock.setPin(form.newPin, form.currentPin, form.isConfirmedByDevice)
            if (answer == AppLock.Attempt.Unlocked) _form.value = Form(isSaved = true) else refused(answer)
        }
    }

    /** With the lock on, shows the fields for a new PIN. */
    fun startChangingPin() = _form.update { Form(isChangingPin = true) }

    /** The device itself confirmed it's the owner, who may not remember the PIN. */
    fun confirmedByDevice() = _form.update { it.copy(isConfirmedByDevice = true, currentPin = "", refusal = null) }

    fun cancelChangingPin() = _form.update { Form() }

    fun askToTurnOff() = _form.update { it.copy(isTurningOff = true, currentPin = "", problem = null, refusal = null) }

    fun cancelTurnOff() = _form.update { it.copy(isTurningOff = false, currentPin = "", problem = null, refusal = null) }

    fun turnOff() {
        val pin = _form.value.currentPin
        if (_form.value.isChecking) return
        _form.update { it.copy(isChecking = true) }
        launchCatching(onFailure = ::notSaved) {
            val answer = lock.turnOff(pin)
            if (answer == AppLock.Attempt.Unlocked) _form.value = Form() else refused(answer)
        }
    }

    private suspend fun refused(answer: AppLock.Attempt) {
        _form.update { it.copy(refusal = answer, currentPin = "", isChecking = false) }
        if (answer is AppLock.Attempt.Wait) {
            delay(answer.duration)
            _form.update { if (it.refusal === answer) it.copy(refusal = null) else it }
        }
    }

    /** The lock stays as it was, and the form says so rather than looking as if nothing was pressed. */
    private fun notSaved(@Suppress("UNUSED_PARAMETER") error: Throwable) = _form.update { it.copy(problem = Problem.NotSaved, isChecking = false) }

    private fun String.digits() = filter { it in '0'..'9' }.take(AppLock.PIN_LENGTH.last)

    enum class Problem { TooShort, Mismatch, NotSaved }

    data class Form(
        val newPin: String = "",
        val repeatPin: String = "",
        val problem: Problem? = null,
        val isSaved: Boolean = false,
        val isTurningOff: Boolean = false,
        val currentPin: String = "",
        /** Why [currentPin] didn't do: it's wrong, or there were too many tries. */
        val refusal: AppLock.Attempt? = null,
        val isConfirmedByDevice: Boolean = false,
        /** A second press mustn't use up another of the few tries. */
        val isChecking: Boolean = false,
        val isChangingPin: Boolean = false,
    )
}
