package io.github.tiper.vigil.feature.devicecamera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.interruptionSeen
import io.github.tiper.vigil.domain.model.makerListChecked
import io.github.tiper.vigil.domain.usecase.ObserveDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.UpdateDeviceCameraUseCase
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DeviceCameraUiState(val settings: DeviceCameraSettings, val status: DeviceCameraStatus)

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class DeviceCameraViewModel(
    observe: ObserveDeviceCameraUseCase,
    private val update: UpdateDeviceCameraUseCase,
) : ViewModel() {

    /** `null` until loaded. */
    val state: StateFlow<DeviceCameraUiState?> = combine(observe(), observe.status, ::DeviceCameraUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Set while the sign-in last typed can't be used. */
    private val _invalidSignIn = MutableStateFlow(false)
    val invalidSignIn: StateFlow<Boolean> = _invalidSignIn.asStateFlow()

    fun enable(enabled: Boolean) = change { it.copy(enabled = enabled) }

    fun lens(lens: DeviceCameraLens) = change { it.copy(lens = lens) }

    fun mode(mode: DeviceCameraMode) = change { it.copy(mode = mode) }

    fun sound(sound: Boolean) = change { it.copy(sound = sound) }

    fun night(night: Boolean) = change { it.copy(night = night) }

    fun nightMono(nightMono: Boolean) = change { it.copy(nightMono = nightMono) }

    fun comeBack(comeBack: Boolean) = change { it.copy(comeBack = comeBack) }

    /** Whether the user has let Vigil run in the maker's list of apps that may run in the background. */
    fun makerListChecked(checked: Boolean) = change { it.makerListChecked(checked) }

    fun interruptionSeen() = change { it.interruptionSeen() }

    fun signIn(username: String, password: String) {
        // One that couldn't be saved isn't in use either.
        launchCatching(onFailure = { _invalidSignIn.value = true }) {
            _invalidSignIn.value = !update.signIn(Credentials(username.trim(), password))
        }
    }

    fun newPassword() {
        _invalidSignIn.value = false
        launchCatching { update.newPassword() }
    }

    private fun change(transform: (DeviceCameraSettings) -> DeviceCameraSettings) {
        launchCatching { update(transform) }
    }
}
