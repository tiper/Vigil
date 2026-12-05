package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class VideoTeeTest {
    private fun frame(timestamp: Long, isKeyframe: Boolean = false) = VideoFrame(emptyList(), timestamp, isKeyframe)

    @Test
    fun aDecoderStartsFromTheLatestKeyframe() = runTest {
        val tee = VideoTee()
        listOf(frame(0, isKeyframe = true), frame(1), frame(2, isKeyframe = true), frame(3)).forEach { tee.send(it) }

        assertEquals(listOf(2L, 3L), tee.frames.take(2).toList().map { it.timestamp })
    }

    @Test
    fun aDecoderGetsWhatComesAfter() = runTest {
        val tee = VideoTee()
        tee.send(frame(0, isKeyframe = true))
        val got = mutableListOf<VideoFrame>()
        val decoding = launch { tee.frames.take(3).toList(got) }
        runCurrent()
        tee.send(frame(1))
        tee.send(frame(2))
        decoding.join()

        assertEquals(listOf(0L, 1L, 2L), got.map { it.timestamp })
    }

    @Test
    fun aDecoderStartingAgainStartsAtTheKeyframeAgain() = runTest {
        val tee = VideoTee()
        listOf(frame(0, isKeyframe = true), frame(1)).forEach { tee.send(it) }
        tee.frames.take(2).toList()

        assertEquals(listOf(0L, 1L), tee.frames.take(2).toList().map { it.timestamp })
    }

    @Test
    fun aDecoderTooFarBehindMissesFramesUntilTheNextKeyframe() = runTest {
        val tee = VideoTee()
        val got = mutableListOf<VideoFrame>()
        val decoding = launch { tee.frames.take(3).toList(got) }
        runCurrent()
        // Nothing waits for it: the camera goes on.
        tee.send(frame(0, isKeyframe = true))
        for (i in 1L..1000L) tee.send(frame(i))
        tee.send(frame(2000, isKeyframe = true))
        tee.send(frame(2001))
        decoding.join()

        assertEquals(listOf(0L, 2000L, 2001L), got.map { it.timestamp })
    }

    @Test
    fun aNewDecoderTakesOverFromTheLast() = runTest {
        val tee = VideoTee()
        tee.send(frame(0, isKeyframe = true))
        val first = mutableListOf<VideoFrame>()
        val firstDecoding = launch { tee.frames.toList(first) }
        runCurrent()
        val second = mutableListOf<VideoFrame>()
        val secondDecoding = launch { tee.frames.take(2).toList(second) }
        runCurrent()
        // The first one's frames end, rather than both decoding.
        firstDecoding.join()
        tee.send(frame(1))
        secondDecoding.join()

        assertEquals(listOf(0L), first.map { it.timestamp })
        assertEquals(listOf(0L, 1L), second.map { it.timestamp })
    }

    @Test
    fun aDecoderStartingInARunTooLongToKeepWaitsForTheNextKeyframe() = runTest {
        val tee = VideoTee()
        tee.send(frame(0, isKeyframe = true))
        for (i in 1L..1000L) tee.send(frame(i))
        val got = mutableListOf<VideoFrame>()
        val decoding = launch { tee.frames.take(2).toList(got) }
        runCurrent()
        // Nothing it could decode: the keyframe this builds on is gone.
        tee.send(frame(1001))
        tee.send(frame(2000, isKeyframe = true))
        tee.send(frame(2001))
        decoding.join()

        assertEquals(listOf(2000L, 2001L), got.map { it.timestamp })
    }
}
