package io.github.tiper.vigil.feature.cameras.onvif

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.usecase.DiscoverOnvifDevicesUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCamerasUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Looks for cameras on the network, for the camera editor to set up. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class OnvifSetupViewModel(
    private val discoverDevices: DiscoverOnvifDevicesUseCase,
    observeCameras: ObserveCamerasUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(OnvifSetupUiState(discoverySupported = discoverDevices.isSupported))
    val state: StateFlow<OnvifSetupUiState> = _state.asStateFlow()

    /** Where the cameras already here are, to tell a device apart from a new one. */
    val addedHosts: StateFlow<Set<String>> = observeCameras()
        .map { cameras -> cameras.mapTo(HashSet()) { hostAndPort(it.source.url).first } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private var scanning: Job? = null

    init {
        scan()
    }

    fun scan() {
        if (!discoverDevices.isSupported) return
        scanning?.cancel()
        _state.update { it.copy(isBusy = true, failed = false) }
        scanning = viewModelScope.launch {
            val devices = catching { discoverDevices() }
            _state.update { it.copy(isBusy = false, failed = devices.isFailure, devices = devices.getOrDefault(it.devices)) }
        }
    }
}

data class OnvifSetupUiState(
    val discoverySupported: Boolean,
    val isBusy: Boolean = false,
    val devices: List<DiscoveredDevice> = emptyList(),
    val failed: Boolean = false,
)
