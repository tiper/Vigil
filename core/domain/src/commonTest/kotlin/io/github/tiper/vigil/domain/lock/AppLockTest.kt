package io.github.tiper.vigil.domain.lock

import io.github.tiper.vigil.domain.repository.AppLockRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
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
    fun turningTheLockOnIsTold() = runTest {
        val turnedOn = mutableListOf<Unit>()
        backgroundScope.launch { lock.turnedOn.collect(turnedOn::add) }
        runCurrent()
        assertEquals(0, turnedOn.size, "no PIN yet")

        pins.pin.value = "1234"
        runCurrent()
        pins.pin.value = "5678"
        runCurrent()
        assertEquals(1, turnedOn.size, "a new PIN is no new lock")
    }

    @Test
    fun aLockThatWasOnAtTheStartIsntTurnedOn() = runTest {
        pins.pin.value = "1234"
        val turnedOn = mutableListOf<Unit>()
        backgroundScope.launch { lock.turnedOn.collect(turnedOn::add) }
        runCurrent()
        assertEquals(0, turnedOn.size)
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
    fun timeBehindVigilsOwnPlayerIsntTimeAway() = runTest {
        pins.pin.value = "1234"
        lock.unlockedByDevice()

        lock.onHidden()
        time += AppLock.GRACE * 4
        lock.onCovered()
        lock.onShown()
        assertEquals(AppLock.State.Unlocked, lock.state.value)

        lock.onHidden()
        time += 10.seconds
        lock.onCovered()
        time += AppLock.GRACE
        lock.onShown()
        assertEquals(AppLock.State.Locked, lock.state.value, "left for something else from the player")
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
    fun closingVigilGivesNoMoreTries() = runTest {
        pins.pin.value = "1234"
        repeat(AppLock.MAX_ATTEMPTS - 1) { lock.unlock("0000") }
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), AppLock(pins, time).unlock("0000"))

        val reopened = AppLock(pins, time)
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), reopened.unlock("1234"), "closed while it was waiting")
        time += AppLock.LOCKOUT
        assertEquals(AppLock.Attempt.WrongPin(4), reopened.unlock("0000"))
        assertEquals(AppLock.Attempt.Unlocked, reopened.unlock("1234"))
        assertEquals(AppLock.Attempt.WrongPin(4), AppLock(pins, time).unlock("0000"))
    }

    @Test
    fun aWaitLeftOverRunsFromWhenVigilOpens() = runTest {
        pins.pin.value = "1234"
        repeat(AppLock.MAX_ATTEMPTS) { lock.unlock("0000") }

        val reopened = AppLock(pins, time)
        reopened.start()
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), reopened.waiting(), "to say so from the start")
        time += AppLock.LOCKOUT
        assertEquals(null, reopened.waiting())
        assertEquals(AppLock.Attempt.Unlocked, reopened.unlock("1234"))
    }

    @Test
    fun opensOnceItTurnsOutThereIsNoPin() = runTest {
        pins.pin.value = "unreadable"
        lock.start()
        backgroundScope.launch { lock.openWithoutPin() }
        runCurrent()
        assertEquals(AppLock.State.Locked, lock.state.value)
        pins.pin.value = null
        runCurrent()
        assertEquals(AppLock.State.Unlocked, lock.state.value)
    }

    @Test
    fun aFullDiskLeavesTheLockWorking() = runTest {
        pins.pin.value = "1234"
        pins.isFull = true
        lock.start()
        assertEquals(AppLock.Attempt.WrongPin(4), lock.unlock("0000"))
        assertEquals(AppLock.Attempt.WrongPin(3), lock.unlock("0000"))
        assertEquals(AppLock.Attempt.Unlocked, lock.unlock("1234"))
    }

    @Test
    fun turningOffNeedsThePin() = runTest {
        lock.setPin("1234")
        assertEquals(AppLock.Attempt.WrongPin(4), lock.turnOff("4321"))
        assertEquals("1234", pins.pin.value)
        assertEquals(AppLock.Attempt.Unlocked, lock.turnOff("1234"))
        assertEquals(null, pins.pin.value)
    }

    @Test
    fun changingThePinNeedsTheOldOne() = runTest {
        assertEquals(AppLock.Attempt.Unlocked, lock.setPin("1234"))
        assertEquals(AppLock.Attempt.WrongPin(4), lock.setPin("5678"))
        assertEquals(AppLock.Attempt.WrongPin(3), lock.setPin("5678", current = "0000"))
        assertEquals("1234", pins.pin.value)
        assertEquals(AppLock.Attempt.Unlocked, lock.setPin("5678", current = "1234"))
        assertEquals("5678", pins.pin.value)
    }

    @Test
    fun theDeviceCanVouchForAForgottenPin() = runTest {
        lock.setPin("1234")
        assertEquals(AppLock.Attempt.Unlocked, lock.setPin("5678", confirmedByDevice = true))
        assertEquals("5678", pins.pin.value)
    }

    @Test
    fun settingsAreNoPlaceToGuessThePin() = runTest {
        lock.setPin("1234")
        repeat(AppLock.MAX_ATTEMPTS) { lock.turnOff("0000") }
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), lock.turnOff("1234"))
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), lock.setPin("5678", current = "1234"))
        assertEquals("1234", pins.pin.value)
    }

    @Test
    fun pinsAreFourToEightDigits() {
        assertTrue(AppLock.isValidPin("1234"))
        assertTrue(AppLock.isValidPin("12345678"))
        assertFalse(AppLock.isValidPin("123"))
        assertFalse(AppLock.isValidPin("123456789"))
        assertFalse(AppLock.isValidPin("12a4"))
    }

    @Test
    fun aPinTheDeviceWontOpenCostsNoTries() = runTest {
        pins.pin.value = "1234"
        pins.isOpen = false
        lock.start()
        repeat(AppLock.MAX_ATTEMPTS * 2) { assertEquals(AppLock.Attempt.Unreadable, lock.unlock("1234")) }
        assertEquals(0, pins.writes)
        pins.isOpen = true
        assertEquals(AppLock.Attempt.Unlocked, lock.unlock("1234"))
    }

    @Test
    fun aWaitTheDeviceWouldntTellOfIsStillThere() = runTest {
        pins.pin.value = "1234"
        lock.start()
        repeat(AppLock.MAX_ATTEMPTS) { lock.unlock("0000") }

        pins.isOpen = false
        val reopened = AppLock(pins, time)
        reopened.start()
        assertEquals(AppLock.Attempt.Unreadable, reopened.unlock("1234"))
        pins.isOpen = true
        assertEquals(AppLock.Attempt.Wait(AppLock.LOCKOUT), reopened.unlock("1234"))
    }

    private class Pins : AppLockRepository {
        private var failures = 0
        var writes = 0
        var isOpen = true
        override suspend fun failures(): Int? = failures.takeIf { isOpen }
        var isFull = false
        override suspend fun setFailures(count: Int) {
            check(!isFull) { "no room" }
            check(isOpen) { "would replace the key" }
            writes++
            failures = count
        }

        val pin = MutableStateFlow<String?>(null)
        override fun observeEnabled(): Flow<Boolean> = pin.map { it != null }
        override suspend fun setPin(pin: String?) {
            this.pin.value = pin
        }
        override suspend fun canRead(): Boolean = isOpen
        override suspend fun matches(pin: String): Boolean = isOpen && pin == this.pin.value
    }
}
