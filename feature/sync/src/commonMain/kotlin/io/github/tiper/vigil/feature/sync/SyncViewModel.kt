package io.github.tiper.vigil.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncPeer
import io.github.tiper.vigil.domain.model.SyncState
import io.github.tiper.vigil.domain.usecase.LeaveSyncUseCase
import io.github.tiper.vigil.domain.usecase.ObserveSyncStateUseCase
import io.github.tiper.vigil.domain.usecase.PairDeviceUseCase
import io.github.tiper.vigil.domain.usecase.RenameDeviceUseCase
import io.github.tiper.vigil.domain.usecase.StopWaitingForPairingUseCase
import io.github.tiper.vigil.domain.usecase.WaitForPairingUseCase
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Pairing with a device that's waiting: which one, and how the last try went. */
data class PairingDialog(val peer: SyncPeer, val busy: Boolean = false, val result: PairingResult? = null)

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SyncViewModel(
    observeState: ObserveSyncStateUseCase,
    private val waitForPairing: WaitForPairingUseCase,
    private val stopWaiting: StopWaitingForPairingUseCase,
    private val pairDevice: PairDeviceUseCase,
    private val leaveSync: LeaveSyncUseCase,
    private val renameDevice: RenameDeviceUseCase,
    /** Outlives this screen, for what's done as it goes. */
    private val appScope: CoroutineScope,
) : ViewModel() {

    /** `null` until loaded. */
    val state: StateFlow<SyncState?> = observeState().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _pairing = MutableStateFlow<PairingDialog?>(null)
    val pairing: StateFlow<PairingDialog?> = _pairing.asStateFlow()

    /** Set once a pairing from here worked, to say so. */
    private val _justPaired = MutableStateFlow(false)
    val justPaired: StateFlow<Boolean> = _justPaired.asStateFlow()

    fun showCode() {
        launchCatching { waitForPairing() }
    }

    fun hideCode() {
        launchCatching { stopWaiting() }
    }

    /** The try in flight, dropped when its dialog closes or gives way to another device's. */
    private var pairingJob: Job? = null

    fun startPairing(peer: SyncPeer) {
        pairingJob?.cancel()
        _pairing.value = PairingDialog(peer)
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        _pairing.value = null
    }

    fun pair(code: String) {
        val dialog = _pairing.value ?: return
        _pairing.value = dialog.copy(busy = true, result = null)
        pairingJob?.cancel()
        // A failure that isn't an answer, such as saving the pairing, reads as not reaching it.
        pairingJob = launchCatching(onFailure = { _pairing.value = dialog.copy(busy = false, result = PairingResult.Unreachable) }) {
            val result = pairDevice(dialog.peer.id, code)
            if (result == PairingResult.Paired) {
                _pairing.value = null
                _justPaired.value = true
            } else {
                _pairing.value = dialog.copy(busy = false, result = result)
            }
        }
    }

    fun leave() {
        _justPaired.value = false
        launchCatching { leaveSync() }
    }

    fun rename(name: String) {
        launchCatching { renameDevice(name) }
    }

    override fun onCleared() {
        // Leaving the screen takes the code down: nobody's there to read it.
        appScope.launch { catching { stopWaiting() } }
    }
}
