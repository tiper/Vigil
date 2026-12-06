package io.github.tiper.vigil.android.devicecamera

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraAccessException.CAMERA_DISABLED
import android.hardware.camera2.CameraAccessException.CAMERA_DISCONNECTED
import android.hardware.camera2.CameraAccessException.CAMERA_ERROR
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class RefusedSessionTest {
    // The unit tests' Android can't say an exception's reason, so each test says it instead.
    private fun failing(reason: Int): (CameraAccessException) -> Int = { reason }

    @Test
    fun aSessionComesThrough(): Unit = runBlocking {
        assertEquals("session", awaitSession<String> { answer -> answer("session") })
    }

    @Test
    fun aCameraThatSaysItCantDrawOnTheSurfacesLeavesTheNextSetToTry(): Unit = runBlocking {
        assertNull(awaitSession<String> { answer -> answer(null) })
    }

    @Test
    fun aCameraThatRefusesTheSurfacesByFailingLeavesTheNextSetToTry(): Unit = runBlocking {
        assertNull(awaitSession<String>(failing(CAMERA_ERROR)) { throw CameraAccessException(CAMERA_ERROR) })
    }

    @Test
    fun aCameraThatBothAnswersAndFailsIsOnlyRefusedOnce(): Unit = runBlocking {
        assertNull(
            awaitSession<String>(failing(CAMERA_ERROR)) { answer ->
                answer(null)
                throw CameraAccessException(CAMERA_ERROR)
            },
        )
    }

    @Test
    fun aDisabledCameraStillStopsTheCamera(): Unit = runBlocking {
        assertFailsWith<CameraAccessException> {
            awaitSession<String>(failing(CAMERA_DISABLED)) { throw CameraAccessException(CAMERA_DISABLED) }
        }
    }

    @Test
    fun aDisconnectedCameraStillStopsTheCamera(): Unit = runBlocking {
        assertFailsWith<CameraAccessException> {
            awaitSession<String>(failing(CAMERA_DISCONNECTED)) { throw CameraAccessException(CAMERA_DISCONNECTED) }
        }
    }

    @Test
    fun anyOtherFailureStillStopsTheCamera(): Unit = runBlocking {
        assertFailsWith<IllegalStateException> {
            awaitSession<String> { throw IllegalStateException("closed") }
        }
    }
}
