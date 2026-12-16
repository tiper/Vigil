package io.github.tiper.vigil.feature.motion

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class MotionAlertViewModelTest {
    private val alerts = MutableSharedFlow<MotionEvent>()
    private val event = MotionEvent("1", CameraId("door"), "Front door", Instant.fromEpochSeconds(1_800_000_000), jpeg = null)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun TestScope.alerted(held: Boolean): MotionAlertViewModel {
        val viewModel = MotionAlertViewModel(alerts)
        viewModel.hold(held)
        runCurrent()
        alerts.emit(event)
        runCurrent()
        return viewModel
    }

    @Test
    fun goesAwayByItself() = runTest {
        val viewModel = alerted(held = false)
        advanceTimeBy(9.seconds)
        assertSame(event, viewModel.alert.value)
        advanceTimeBy(2.seconds)
        assertNull(viewModel.alert.value)
    }

    @Test
    fun waitingOutOfSightDoesntUseItsTimeUp() = runTest {
        val viewModel = alerted(held = true)
        advanceTimeBy(59.seconds)
        viewModel.hold(false)
        advanceTimeBy(9.seconds)
        assertSame(event, viewModel.alert.value)
        advanceTimeBy(2.seconds)
        assertNull(viewModel.alert.value)
    }

    @Test
    fun whatsLongOverIsntShownAnyMore() = runTest {
        val viewModel = alerted(held = true)
        advanceTimeBy(61.seconds)
        assertNull(viewModel.alert.value)
    }
}
