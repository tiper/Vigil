package io.github.tiper.vigil.domain.lock

import io.github.tiper.vigil.domain.repository.AppLockRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class AppLockTest {
    private val time = TestTimeSource()
    private val pins = Pins()
    private val lock = AppLock(pins, time)

    @Test
    fun startsUnlockedWithoutAPin() = runTest {
        lock.start()
        assertEquals(AppLock.State.Unlocked, lock.state.value)
    }

    @Test
    fun startsLockedWithAPin() = runTest {
        pins.pin.value = "1234"
        lock.start()
        assertEquals(AppLock.State.Locked, lock.state.value)
        assertEquals(AppLock.Attempt.WrongPin(4), lock.unlock("0000"))
        assertEquals(AppLock.Attempt.Unlocked, lock.unlock("1234"))
        assertEquals(AppLock.State.Unlocked, lock.state.value)
    }

    @Test
    fun locksAgainAfterTimeAway() = runTest {
        pins.pin.value = "1234"
        lock.unlockedByDevice()

        lock.onHidden()
        time += 10.seconds
        lock.onShown()
        assertEquals(AppLock.State.Unlocked, lock.state.value, "a quick look elsewhere")

        lock.onHidden()
        time += AppLock.GRACE
        lock.onShown()
        assertEquals(AppLock.State.Locked, lock.state.value)
    }

    @Test
    fun waitsAfterTooManyWrongPins() = runTest {
        pins.pin.value = "1234"
        lock.start()
        repeat(AppLock.MAX_ATTEMPTS - 1) { lock.unlock("0000") }
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), lock.unlock("0000"))
        time += 10.seconds
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT - 10.seconds), lock.unlock("1234"), "even the right PIN waits")
        time += AppLock.LOCKOUT
        assertEquals(AppLock.Attempt.Unlocked, lock.unlock("1234"))
    }

    @Test
    fun turningOffNeedsThePin() = runTest {
        lock.setPin("1234")
        assertFalse(lock.turnOff("4321"))
        assertTrue(lock.turnOff("1234"))
        assertEquals(null, pins.pin.value)
    }

    @Test
    fun pinsAreFourToEightDigits() {
        assertTrue(AppLock.isValidPin("1234"))
        assertTrue(AppLock.isValidPin("12345678"))
        assertFalse(AppLock.isValidPin("123"))
        assertFalse(AppLock.isValidPin("123456789"))
        assertFalse(AppLock.isValidPin("12a4"))
    }

    private class Pins : AppLockRepository {
        val pin = MutableStateFlow<String?>(null)
        override fun observeEnabled(): Flow<Boolean> = pin.map { it != null }
        override suspend fun setPin(pin: String?) {
            this.pin.value = pin
        }
        override suspend fun matches(pin: String): Boolean = pin == this.pin.value
    }
}
