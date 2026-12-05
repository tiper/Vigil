package io.github.tiper.vigil.data

import io.github.tiper.vigil.data.repository.StreamMeter
import io.github.tiper.vigil.domain.model.StreamStats
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class StreamMeterTest {
    private val time = TestTimeSource()

    @Test
    fun reportsOncePerSecond() {
        val meter = StreamMeter("MJPEG", time)
        meter.setResolution(1280, 720)
        assertNull(meter.add(1000)) // starts the clock
        repeat(9) {
            time += 100.milliseconds
            assertNull(meter.add(2048))
        }
        time += 100.milliseconds
        assertEquals(StreamStats("MJPEG", 1280, 720, framesPerSecond = 10.0, bytesPerSecond = 20480), meter.add(2048))
    }

    @Test
    fun slowSnapshotsReportTheirRealRate() {
        val meter = StreamMeter("JPEG", time)
        meter.add(500)
        time += 5.seconds
        assertEquals(0.2, meter.add(500)?.framesPerSecond)
    }
}
