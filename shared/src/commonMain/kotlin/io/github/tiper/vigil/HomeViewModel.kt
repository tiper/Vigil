package io.github.tiper.vigil

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.usecase.ObserveUnseenMotionEventsUseCase
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class HomeViewModel(observeUnseenEvents: ObserveUnseenMotionEventsUseCase) : ViewModel() {
    /** Motion events that haven't been looked at yet. */
    val unseenEvents: StateFlow<Int> = observeUnseenEvents().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
