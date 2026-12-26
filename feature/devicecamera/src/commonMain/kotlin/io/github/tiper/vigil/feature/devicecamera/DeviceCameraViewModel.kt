package io.github.tiper.vigil.feature.devicecamera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.interruptionSeen
import io.github.tiper.vigil.domain.model.makerListChecked
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.UpdateDeviceCameraUseCase
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn

data class DeviceCameraUiState(val settings: DeviceCameraSettings, val status: DeviceCameraStatus)

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class DeviceCameraViewModel(
    private val observe: ObserveDeviceCameraUseCase,
    private val update: UpdateDeviceCameraUseCase,
    observeCamera: ObserveCameraUseCase,
) : ViewModel() {

    /** `null` until loaded. */
    val state: StateFlow<DeviceCameraUiState?> = combine(observe(), observe.status, ::DeviceCameraUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Which way up viewers turned this device's picture. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val orientation: StateFlow<PictureOrientation> = observe().map { it.cameraId }.distinctUntilChanged()
        .flatMapLatest { observeCamera(it) }
        .map { it?.orientation ?: PictureOrientation() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PictureOrientation())

    /** What this device sees now; `null` if it couldn't be had. */
    suspend fun picture(): ByteArray? = catching { observe.picture() }.getOrNull()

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

    private val _notSaved = Channel<Unit>(Channel.CONFLATED)

    /** Each time a setting couldn't be kept, as on a full disk, to say so: its control still shows what's kept. */
    val notSaved: Flow<Unit> = _notSaved.receiveAsFlow()

    fun newPassword() {
        _invalidSignIn.value = false
        save { update.newPassword() }
    }

    private fun change(transform: (DeviceCameraSettings) -> DeviceCameraSettings) = save { update(transform) }

    private fun save(block: suspend () -> Unit) {
        launchCatching(onFailure = { _notSaved.trySend(Unit) }) { block() }
    }
}
