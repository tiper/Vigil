package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class PreRollTest {
    private fun frame(seconds: Int, keyframe: Boolean = false) = VideoFrame(emptyList(), seconds * 90_000L, keyframe)

    private val PreRoll.seconds get() = frames.map { (it.timestamp / 90_000).toInt() }

    @Test
    fun startsAtAKeyframe() {
        val roll = PreRoll(5.seconds)
        roll.add(frame(0))
        roll.add(frame(1, keyframe = true))
        roll.add(frame(2))
        assertEquals(listOf(1, 2), roll.seconds)
    }

    @Test
    fun keepsTheNewestKeyframeThatCoversTheSpan() {
        val roll = PreRoll(5.seconds)
        (0..12).forEach { roll.add(frame(it, keyframe = it % 4 == 0)) }
        // The keyframe at 4 is the latest one at least 5 seconds behind the one at 12.
        assertEquals((4..12).toList(), roll.seconds)
    }

    @Test
    fun aNewConnectionStartsAgain() {
        val roll = PreRoll(5.seconds)
        roll.add(frame(10, keyframe = true))
        roll.add(frame(11))
        roll.add(frame(1))
        assertEquals(emptyList(), roll.seconds)
        roll.add(frame(2, keyframe = true))
        assertEquals(listOf(2), roll.seconds)
    }

    @Test
    fun aCameraThatStopsSendingKeyframesStartsAgain() {
        val roll = PreRoll(5.seconds)
        roll.add(frame(0, keyframe = true))
        // Frozen timestamps, so only counting the frames bounds it.
        repeat(PreRoll.MAX_FRAMES) { roll.add(frame(0)) }
        assertEquals(emptyList(), roll.seconds)
        roll.add(frame(1, keyframe = true))
        assertEquals(listOf(1), roll.seconds)
    }

    /** One big NAL unit, which every frame shares so that the test itself needs little memory. */
    private val megabyte = ByteArray(1024 * 1024)

    @Test
    fun hugeFramesWithoutAKeyframeStartAgain() {
        val roll = PreRoll(5.seconds)
        roll.add(frame(0, keyframe = true))
        repeat(64) { roll.add(VideoFrame(listOf(megabyte), it.toLong(), isKeyframe = false)) }
        assertEquals(emptyList(), roll.seconds, "past 64 MB there's no later keyframe to keep from")
        roll.add(frame(1))
        assertEquals(emptyList(), roll.seconds, "nothing to play it from")
        roll.add(frame(2, keyframe = true))
        assertEquals(listOf(2), roll.seconds)
    }

    @Test
    fun hugeFramesKeepWhatFitsFromALaterKeyframe() {
        val roll = PreRoll(5.seconds)
        // Every frame in the same second, so only their size drops any.
        repeat(100) { roll.add(VideoFrame(listOf(megabyte), it.toLong(), isKeyframe = it % 10 == 0)) }
        assertEquals((40L..99L).toList(), roll.frames.map { it.timestamp })
    }
}
