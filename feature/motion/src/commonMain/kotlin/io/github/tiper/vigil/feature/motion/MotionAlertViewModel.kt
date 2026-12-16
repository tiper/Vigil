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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The motion alert on screen, if any. Each alert replaces the previous one and goes away by itself. */
@OptIn(ExperimentalCoroutinesApi::class)
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MotionAlertViewModel internal constructor(alerts: Flow<MotionEvent>) : ViewModel() {

    @Inject
    constructor(observeAlerts: ObserveMotionAlertsUseCase) : this(observeAlerts())

    private val _alert = MutableStateFlow<MotionEvent?>(null)
    val alert: StateFlow<MotionEvent?> = _alert.asStateFlow()

    private val held = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            alerts.collectLatest { event ->
                _alert.value = event
                // The time out of sight doesn't count, but what's long over isn't worth an interruption any more.
                // At most, however often it has to wait.
                withTimeoutOrNull(WORTH_TELLING + SHOWN_FOR) {
                    held.mapLatest { delay(if (it) WORTH_TELLING else SHOWN_FOR) }.first()
                }
                _alert.value = null
            }
        }
    }

    /** Something else needs the room just now, so the alert waits out of sight. */
    fun hold(hold: Boolean) {
        held.value = hold
    }

    fun dismiss() {
        _alert.value = null
    }

    private companion object {
        val SHOWN_FOR = 10.seconds
        val WORTH_TELLING = 60.seconds
    }
}
