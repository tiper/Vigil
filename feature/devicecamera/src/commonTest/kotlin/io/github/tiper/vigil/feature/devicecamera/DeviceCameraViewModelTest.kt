package io.github.tiper.vigil.feature.devicecamera

import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.repository.DeviceCameraRepository
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.UpdateDeviceCameraUseCase
import io.github.tiper.vigil.testing.FakeCameras
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceCameraViewModelTest {
    private class FakeDeviceCamera : DeviceCameraRepository {
        val settings = MutableStateFlow(DeviceCameraSettings())
        var failing = false

        override fun observeSettings() = settings

        override suspend fun update(transform: (DeviceCameraSettings) -> DeviceCameraSettings) {
            if (failing) error("Disk full")
            settings.update(transform)
        }

        override suspend fun newPassword() = update { it.copy(credentials = it.credentials.copy(password = "new")) }

        override val status = MutableStateFlow<DeviceCameraStatus>(DeviceCameraStatus.Off)

        override fun report(status: DeviceCameraStatus) = Unit

        override suspend fun picture(): ByteArray? = null

        override suspend fun offerPictures(take: suspend () -> ByteArray?): Nothing = awaitCancellation()
    }

    private val camera = FakeDeviceCamera()
    private val viewModel by lazy {
        DeviceCameraViewModel(ObserveDeviceCameraUseCase(camera), UpdateDeviceCameraUseCase(camera), ObserveCameraUseCase(FakeCameras()))
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aSettingThatCannotBeSavedSaysSoAndStaysAsItWas() = runTest {
        camera.failing = true
        val changes = listOf(
            { viewModel.enable(true) },
            { viewModel.lens(DeviceCameraLens.Front) },
            { viewModel.mode(DeviceCameraMode(1280, 720, 30)) },
            { viewModel.sound(true) },
            { viewModel.night(false) },
            { viewModel.nightMono(true) },
            { viewModel.comeBack(true) },
            { viewModel.makerListChecked(true) },
            { viewModel.interruptionSeen() },
            { viewModel.newPassword() },
        )
        changes.forEach { change ->
            change()
            assertNotNull(withTimeoutOrNull(1.seconds) { viewModel.notSaved.first() })
        }
        assertEquals(DeviceCameraSettings(), camera.settings.value)
    }

    @Test
    fun aSignInThatCannotBeSavedSaysItCannotBeUsedOnly() = runTest {
        camera.failing = true
        viewModel.signIn("garden", "another-password")
        assertTrue(viewModel.invalidSignIn.value)
        assertNull(withTimeoutOrNull(1.seconds) { viewModel.notSaved.first() })
        assertEquals(DeviceCameraSettings(), camera.settings.value)
    }

    @Test
    fun aSavedSettingSaysNothing() = runTest {
        viewModel.sound(true)
        assertNull(withTimeoutOrNull(1.seconds) { viewModel.notSaved.first() })
        assertTrue(camera.settings.value.sound)
    }
}
