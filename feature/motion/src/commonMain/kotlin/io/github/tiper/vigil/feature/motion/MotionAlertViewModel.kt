package io.github.tiper.vigil.feature.motion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.usecase.ObserveMotionAlertsUseCase
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The motion alert on screen, if any. Each alert replaces the previous one and goes away by itself. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MotionAlertViewModel(observeAlerts: ObserveMotionAlertsUseCase) : ViewModel() {

    private val _alert = MutableStateFlow<MotionEvent?>(null)
    val alert: StateFlow<MotionEvent?> = _alert.asStateFlow()

    init {
        viewModelScope.launch {
            observeAlerts().collectLatest { event ->
                _alert.value = event
                delay(SHOWN_FOR)
                _alert.value = null
            }
        }
    }

    fun dismiss() {
        _alert.value = null
    }

    private companion object {
        val SHOWN_FOR = 10.seconds
    }
}
