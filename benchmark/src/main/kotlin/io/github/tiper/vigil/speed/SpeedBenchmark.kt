package io.github.tiper.vigil.speed

import android.content.Intent
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import org.junit.Rule
import org.junit.Test

/**
 * How long Vigil makes people wait, in its benchmark build with the made-up camera that
 * `BenchmarkCamera` adds. Nothing here reads the screen, so a new look doesn't break it.
 */
class SpeedBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    private val vigil = Intent(Intent.ACTION_MAIN).setClassName(VIGIL, "io.github.tiper.vigil.android.MainActivity")

    /** From starting Vigil, with no process of it running, to the first thing it draws. */
    @Test
    fun coldStart() = rule.measureRepeated(
        packageName = VIGIL,
        metrics = listOf(StartupTimingMetric()),
        iterations = 20,
        startupMode = StartupMode.COLD,
    ) {
        startActivityAndWait(vigil)
    }

    /** From asking a running Vigil for a camera, as a notification or shortcut does, to the camera's first live picture being drawn. */
    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun openCamera() = rule.measureRepeated(
        packageName = VIGIL,
        metrics = listOf(FirstPictureMetric()),
        iterations = 20,
        setupBlock = {
            // A connection or a decoder left from the last time would make this one faster.
            killProcess()
            startActivityAndWait(vigil)
            Thread.sleep(SETTLE_MS)
        },
    ) {
        // FirstPictureMetric needs to see which videos were playing already: a weak device shows a grid only its keyframes, one a second.
        Thread.sleep(1_500)
        startActivityAndWait(Intent(vigil).putExtra("io.github.tiper.vigil.CAMERA_ID", "benchmark"))
        Thread.sleep(SETTLE_MS)
    }

    private companion object {
        const val VIGIL = "io.github.tiper.vigil.benchmark"

        /** Long enough for a slow phone to play a camera. Waiting for a view instead would have Vigil describe its screen all along, which takes time of its own. */
        const val SETTLE_MS = 4_000L
    }
}
