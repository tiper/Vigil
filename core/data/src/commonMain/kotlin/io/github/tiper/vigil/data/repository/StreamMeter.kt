package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.domain.model.StreamStats
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Counts what a connection receives and reports it about once a second. */
internal class StreamMeter(var codec: String, private val timeSource: TimeSource = TimeSource.Monotonic) {
    private var since: TimeMark? = null
    private var frames = 0
    private var bytes = 0L

    var width: Int? = null
        private set
    var height: Int? = null
        private set

    fun setResolution(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    /**
     * Counts a frame of [size] bytes. The first frame only starts the clock, so a camera that
     * sends a picture every few seconds reports its real rate.
     *
     * @return the rates since the last report, once a second or more has passed.
     */
    fun add(size: Int): StreamStats? {
        val start = since ?: run {
            since = timeSource.markNow()
            return null
        }
        frames++
        bytes += size
        val elapsed = start.elapsedNow()
        if (elapsed < 1.seconds) return null
        val seconds = elapsed.toDouble(DurationUnit.SECONDS)
        since = timeSource.markNow()
        return StreamStats(codec, width, height, frames / seconds, (bytes / seconds).toLong()).also {
            frames = 0
            bytes = 0
        }
    }
}
