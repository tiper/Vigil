package io.github.tiper.vigil.speed

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.Metric.CaptureInfo
import androidx.benchmark.macro.Metric.Measurement
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * From the app being handed an intent to the first picture drawn of a video that wasn't playing
 * before it, read from what Android itself traces.
 *
 * Android counts the pictures waiting in each video's SurfaceTexture: one arriving from the decoder
 * takes the count up, and drawing it takes it down. The first drop after the video's first picture
 * arrives is that picture drawn, even if a second one is already waiting.
 */
@OptIn(ExperimentalMetricApi::class)
class FirstPictureMetric : TraceMetric() {
    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        val app = captureInfo.targetPackageName
        val drawn = traceSession.query(
            """
            WITH
            opened AS (
                SELECT min(slice.ts) AS ts FROM slice
                JOIN thread_track ON slice.track_id = thread_track.id JOIN thread USING (utid) JOIN process USING (upid)
                WHERE process.name = '$app' AND slice.name = 'activityNewIntent'
            ),
            waiting AS (
                SELECT counter.ts, counter.value, track.name AS video,
                    lag(counter.value) OVER (PARTITION BY counter.track_id ORDER BY counter.ts) AS before
                FROM counter
                JOIN process_counter_track AS track ON counter.track_id = track.id JOIN process USING (upid)
                WHERE process.name = '$app' AND track.name GLOB 'SurfaceTexture-*'
            ),
            arrived AS (
                SELECT video, min(ts) AS ts FROM waiting WHERE value > 0
                AND video NOT IN (SELECT video FROM waiting, opened WHERE waiting.ts < opened.ts)
                GROUP BY video ORDER BY ts LIMIT 1
            )
            SELECT (min(waiting.ts) - opened.ts) / 1e6 AS ms
            FROM opened, arrived JOIN waiting USING (video)
            WHERE waiting.ts > arrived.ts AND waiting.value < waiting.before
            """.trimIndent(),
        ).firstOrNull()?.get("ms") as? Double
        return listOf(Measurement("firstPictureMs", checkNotNull(drawn) { "No new video was drawn: is the fake camera running, and were the device and the computer running it not too busy?" }))
    }
}
