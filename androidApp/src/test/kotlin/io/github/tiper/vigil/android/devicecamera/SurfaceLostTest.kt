package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SurfaceLostTest {
    @Test
    fun aSurfaceGoneBeforeTheSessionIsToldApartFromSettingsRefused(): Unit = runBlocking {
        // What Android throws when an encoder has dropped the surface it gave out.
        assertFailsWith<SurfaceLostException> {
            awaitSession<String> { throw IllegalArgumentException("Surface was abandoned") }
        }
    }

    @Test
    fun aStartThatLostASurfaceStartsOnceMore(): Unit = runBlocking {
        var starts = 0
        val started = againIfSurfaceLost {
            starts++
            if (starts == 1) throw SurfaceLostException(IllegalArgumentException("Surface was abandoned"))
            "streaming"
        }
        assertEquals("streaming", started)
        assertEquals(2, starts)
    }

    @Test
    fun aLostSurfaceIsReportedOnceBeforeStartingAgain(): Unit = runBlocking {
        val lost = SurfaceLostException(IllegalArgumentException("Surface was abandoned"))
        val reported = mutableListOf<SurfaceLostException>()
        var starts = 0
        againIfSurfaceLost(onLost = { reported += it }) {
            if (starts++ == 0) throw lost
        }
        assertEquals(listOf(lost), reported)
    }

    @Test
    fun aCameraUnavailableOnTheSecondStartKeepsItsReason(): Unit = runBlocking {
        var starts = 0
        val failure = assertFailsWith<CameraUnavailableException> {
            againIfSurfaceLost<Nothing> {
                if (starts++ == 0) throw SurfaceLostException(IllegalArgumentException("Surface was abandoned"))
                throw CameraUnavailableException("The camera failed", needsOpening = true)
            }
        }
        assertTrue(failure.needsOpening)
    }

    @Test
    fun aStartThatLosesASurfaceTwiceLeavesTheCameraUnavailable(): Unit = runBlocking {
        var starts = 0
        assertFailsWith<CameraUnavailableException> {
            againIfSurfaceLost<Nothing> {
                starts++
                throw SurfaceLostException(IllegalArgumentException("Surface was abandoned"))
            }
        }
        assertEquals(2, starts)
    }

    @Test
    fun aCameraThatCantBeUsedIsNotStartedAgainAtOnce(): Unit = runBlocking {
        var starts = 0
        assertFailsWith<CameraUnavailableException> {
            againIfSurfaceLost<Nothing> {
                starts++
                throw CameraUnavailableException("The camera was taken away")
            }
        }
        assertEquals(1, starts)
    }
}
