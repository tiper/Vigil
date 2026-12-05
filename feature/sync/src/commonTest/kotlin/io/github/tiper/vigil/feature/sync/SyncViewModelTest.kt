package io.github.tiper.vigil.feature.sync

import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncPeer
import io.github.tiper.vigil.domain.usecase.LeaveSyncUseCase
import io.github.tiper.vigil.domain.usecase.ObserveSyncStateUseCase
import io.github.tiper.vigil.domain.usecase.PairDeviceUseCase
import io.github.tiper.vigil.domain.usecase.RenameDeviceUseCase
import io.github.tiper.vigil.domain.usecase.StopWaitingForPairingUseCase
import io.github.tiper.vigil.domain.usecase.WaitForPairingUseCase
import io.github.tiper.vigil.testing.FakeSync
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class SyncViewModelTest {
    private val sync = FakeSync()
    private val kitchen = SyncPeer("kitchen", "Kitchen")
    private val garage = SyncPeer("garage", "Garage")

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel() = SyncViewModel(
        observeState = ObserveSyncStateUseCase(sync),
        waitForPairing = WaitForPairingUseCase(sync),
        stopWaiting = StopWaitingForPairingUseCase(sync),
        pairDevice = PairDeviceUseCase(sync),
        leaveSync = LeaveSyncUseCase(sync),
        renameDevice = RenameDeviceUseCase(sync),
        appScope = backgroundScope,
    )

    @Test
    fun aWrongCodeSaysSoAndLetsTheUserTryAgain() = runTest {
        val viewModel = viewModel()
        viewModel.startPairing(kitchen)
        viewModel.pair("ABCD")
        assertTrue(viewModel.pairing.value!!.busy)

        sync.answer.complete(PairingResult.WrongCode)

        assertEquals(PairingDialog(kitchen, busy = false, result = PairingResult.WrongCode), viewModel.pairing.value)
    }

    @Test
    fun aCancelledPairingStaysClosedWhenItsAnswerComes() = runTest {
        val viewModel = viewModel()
        viewModel.startPairing(kitchen)
        viewModel.pair("ABCD")
        viewModel.cancelPairing()

        sync.answer.complete(PairingResult.WrongCode)

        assertNull(viewModel.pairing.value)
    }

    @Test
    fun anotherDevicePickedWhilePairingKeepsItsDialog() = runTest {
        val viewModel = viewModel()
        viewModel.startPairing(kitchen)
        viewModel.pair("ABCD")
        viewModel.startPairing(garage)

        sync.answer.complete(PairingResult.Unreachable)

        assertEquals(PairingDialog(garage), viewModel.pairing.value)
    }

    @Test
    fun aFailedWriteLeavesTheAppRunning() = runTest {
        val viewModel = viewModel()
        sync.failing = true
        viewModel.rename("Hall")
        viewModel.leave()
        viewModel.startPairing(kitchen)
        viewModel.pair("ABCD")

        assertEquals(PairingDialog(kitchen, busy = false, result = PairingResult.Unreachable), viewModel.pairing.value)
    }
}
