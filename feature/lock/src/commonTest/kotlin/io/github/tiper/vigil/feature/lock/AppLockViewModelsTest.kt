package io.github.tiper.vigil.feature.lock

import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.repository.AppLockRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class AppLockViewModelsTest {
    private val pins = Pins()
    private val lock = AppLock(pins)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aSecondPressWhileItLooksCostsNoTry() = runTest {
        val viewModel = AppLockViewModel(lock)
        advanceTimeBy(10)
        viewModel.updatePin("0000")
        viewModel.unlock()
        viewModel.unlock()
        advanceTimeBy(1_000)
        assertEquals(AppLock.Attempt.WrongPin(AppLock.MAX_ATTEMPTS - 1), viewModel.entry.value.problem)
    }

    @Test
    fun theWaitIsSaidUntilItsOver() = runTest {
        val viewModel = AppLockViewModel(lock)
        repeat(AppLock.MAX_ATTEMPTS) {
            viewModel.updatePin("0000")
            viewModel.unlock()
            advanceTimeBy(1_000)
        }
        assertTrue(viewModel.entry.value.problem is AppLock.Attempt.Wait)
        advanceTimeBy(AppLock.LOCKOUT)
        runCurrent()
        assertNull(viewModel.entry.value.problem)
    }

    @Test
    fun theDeviceVouchesForOneChangeOfPin() = runTest {
        val viewModel = AppLockSettingsViewModel(lock)
        viewModel.startChangingPin()
        viewModel.confirmedByDevice()
        viewModel.updateNewPin("5678")
        viewModel.updateRepeatPin("5678")
        viewModel.savePin()
        advanceTimeBy(1_000)
        assertEquals("5678", pins.pin.value)
        assertTrue(viewModel.form.value.isSaved)
        assertFalse(viewModel.form.value.isConfirmedByDevice)
    }

    private class Pins : AppLockRepository {
        val pin = MutableStateFlow<String?>("1234")
        private var failures = 0

        override fun observeEnabled(): Flow<Boolean> = pin.map { it != null }

        override suspend fun setPin(pin: String?) {
            this.pin.value = pin
        }

        override suspend fun canRead(): Boolean = true

        /** Takes a while, as the real one does. */
        override suspend fun matches(pin: String): Boolean {
            delay(100)
            return pin == this.pin.value
        }

        override suspend fun failures(): Int = failures

        override suspend fun setFailures(count: Int) {
            failures = count
        }
    }
}
