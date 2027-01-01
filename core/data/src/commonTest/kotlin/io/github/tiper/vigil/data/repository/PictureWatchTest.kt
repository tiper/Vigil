package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.domain.model.StreamSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** When a connection's pictures are said to have stopped, in milliseconds of the test's clock. */
@OptIn(ExperimentalCoroutinesApi::class)
class PictureWatchTest {
    private val said = ArrayList<Pair<Long, String>>()

    private fun TestScope.watching(source: StreamSource = StreamSource.Mjpeg("http://192.0.2.30/video.mjpg")): PictureWatch {
        val pictures = PictureWatch(source, testTimeSource)
        backgroundScope.launch {
            try {
                pictures.watch { said += testScheduler.currentTime to "stalled" }
            } catch (e: PictureWatch.Stalled) {
                said += testScheduler.currentTime to "dropped"
            }
        }
        runCurrent()
        return pictures
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms.milliseconds)
        runCurrent()
    }

    @Test
    fun manyPicturesDontPutOffTheStallPastTheLastOne() = runTest {
        val pictures = watching()
        // Five seconds at 25 a second, the last at 4 960 ms.
        repeat(125) {
            pictures.came()
            wait(40)
        }
        wait(10_000)
        assertEquals(listOf(7_460L to "stalled", 10_960L to "dropped"), said)
    }

    @Test
    fun aStallIsSaidRightAtTheBoundary() = runTest {
        val pictures = watching()
        pictures.came()
        wait(2_499)
        assertEquals(emptyList(), said)
        wait(1)
        assertEquals(listOf(2_500L to "stalled"), said)
    }

    @Test
    fun aPictureJustBeforeTheBoundaryPutsTheStallOff() = runTest {
        val pictures = watching()
        pictures.came()
        wait(2_499)
        pictures.came()
        wait(2_499)
        assertEquals(emptyList(), said)
        wait(1)
        assertEquals(listOf(4_999L to "stalled"), said)
    }

    @Test
    fun aPictureAfterAStallIsMovingAgainAndWatchedAfresh() = runTest {
        val pictures = watching()
        pictures.came()
        wait(3_000)
        assertEquals(false, pictures.moving)
        pictures.came()
        assertEquals(true, pictures.moving)
        // Not dropped 6 s after the first picture: the second one counts.
        wait(5_000)
        assertEquals(listOf(2_500L to "stalled", 5_500L to "stalled"), said)
        wait(1_000)
        assertEquals(listOf(2_500L to "stalled", 5_500L to "stalled", 9_000L to "dropped"), said)
    }

    @Test
    fun aSnapshotCameraStallsPastItsIntervalAndIsNeverDropped() = runTest {
        val pictures = watching(StreamSource.Snapshot("http://192.0.2.30/still.jpg", refreshInterval = 5.seconds))
        pictures.came()
        wait(7_499)
        assertEquals(emptyList(), said)
        wait(1)
        assertEquals(listOf(7_500L to "stalled"), said)
        wait(60_000)
        assertEquals(listOf(7_500L to "stalled"), said)
    }

    @Test
    fun nothingIsSaidBeforeTheFirstPicture() = runTest {
        watching()
        wait(10_000)
        assertEquals(emptyList(), said)
    }
}
