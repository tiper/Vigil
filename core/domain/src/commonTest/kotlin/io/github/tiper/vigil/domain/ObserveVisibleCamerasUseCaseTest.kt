package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.repository.AppLockRepository
import io.github.tiper.vigil.domain.usecase.ObserveVisibleCamerasUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest

class ObserveVisibleCamerasUseCaseTest {
    private val cameras = FakeCameraRepository()
    private val pin = MutableStateFlow<String?>(null)
    private val lock = AppLock(
        object : AppLockRepository {
            override fun observeEnabled(): Flow<Boolean> = pin.map { it != null }
            override suspend fun setPin(pin: String?) {
                this@ObserveVisibleCamerasUseCaseTest.pin.value = pin
            }
            override suspend fun canRead(): Boolean = true
            override suspend fun matches(pin: String) = pin == this@ObserveVisibleCamerasUseCaseTest.pin.value
            override suspend fun failures() = 0
            override suspend fun setFailures(count: Int) = Unit
        },
    )
    private val visible = ObserveVisibleCamerasUseCase(cameras, lock)

    @Test
    fun theCamerasShowWithoutALock() = runTest {
        val door = Camera(CameraId("door"), "Door", StreamSource.Mjpeg("http://door"))
        cameras.save(door)
        assertEquals(listOf(door), visible().first())
    }

    @Test
    fun nothingOfThemShowsBehindTheLock() = runTest {
        cameras.save(Camera(CameraId("door"), "Door", StreamSource.Mjpeg("http://door")))
        lock.setPin("1234")
        assertNull(visible().first())
    }
}
