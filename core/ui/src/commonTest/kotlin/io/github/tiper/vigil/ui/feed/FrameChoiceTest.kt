package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.ui.feed.FrameChoice.Next
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FrameChoiceTest {
    /** 1080p is 120 × 68 blocks of 16 × 16. */
    private val fullHd = 120L * 68

    @Test
    fun aGridTileOnAFullStreamShowsEveryFrameWhereTheDeviceHasRoom() {
        val budget = DecodeBudget(capacity = fullHd * 120)
        val choice = FrameChoice(smooth = false, budget)
        val taken = choice.play(fps = 15, seconds = 3)
        // Keyframes while it measures the stream, then once more from the latest keyframe, then all of it.
        assertTrue(Next.StartAgain in taken)
        assertEquals(List(15) { Next.Decode }, taken.takeLast(15))
        assertTrue(choice.everyFrame)
    }

    @Test
    fun aGridTileOnALongKeyframeIntervalGoesSmoothWithoutWaitingForTheNextKeyframe() {
        val budget = DecodeBudget(capacity = fullHd * 120)
        val choice = FrameChoice(smooth = false, budget)
        val taken = choice.play(fps = 15, seconds = 3, keyframeEvery = 150)
        // A second to measure the stream, then once more from the keyframe it started on.
        assertEquals(15, taken.indexOf(Next.StartAgain))
    }

    @Test
    fun aGridTileStaysOnKeyframesWhereTheDeviceHasNoRoom() {
        // A Redmi 7A: one 1080p stream at 30 a second is all of it.
        val budget = DecodeBudget(capacity = fullHd * 30)
        val choice = FrameChoice(smooth = false, budget)
        val taken = choice.play(fps = 30, seconds = 3)
        assertEquals(taken.indices.map { if (it % 30 == 0) Next.Decode else Next.Skip }, taken)
    }

    @Test
    fun aViewThatMustShowEveryFrameIsServedFirstWhenTheyStartTogether() {
        val budget = DecodeBudget(capacity = fullHd * 60)
        val viewer = FrameChoice(smooth = true, budget)
        val tile = FrameChoice(smooth = false, budget)
        // Both start together; the viewer asks for its share as soon as it knows the picture's size.
        listOf(viewer, tile).forEach {
            it.next(VideoFrame(emptyList(), clock, isKeyframe = true))
            it.started(1920, 1080)
        }
        tile.play(fps = 25, seconds = 3, start = false)
        viewer.play(fps = 25, seconds = 3, start = false)
        assertTrue(!tile.everyFrame)
    }

    @Test
    fun aViewThatMustShowEveryFrameTakesBackWhatAGridTileWasSpared() {
        val budget = DecodeBudget(capacity = fullHd * 60)
        val tile = FrameChoice(smooth = false, budget)
        tile.play(fps = 25, seconds = 3)
        assertTrue(tile.everyFrame)
        // The viewer opens over the grid while the tile still decodes every frame.
        val viewer = FrameChoice(smooth = true, budget)
        viewer.play(fps = 25, seconds = 2)
        // Within a second, it's back on keyframes.
        val taken = tile.play(fps = 25, seconds = 2, start = false).takeLast(25)
        assertTrue(!tile.everyFrame)
        assertEquals(taken.indices.map { if (it == 0) Next.Decode else Next.Skip }, taken)
        assertEquals(fullHd * 25, budget.used)
    }

    @Test
    fun gridTilesShareWhatIsLeft() {
        val budget = DecodeBudget(capacity = fullHd * 60)
        val tiles = List(3) { FrameChoice(smooth = false, budget) }
        tiles.forEach { it.play(fps = 15, seconds = 2) }
        // Three quarters of 60 a second at 1080p is room for three at 15.
        assertEquals(listOf(true, true, true), tiles.map { it.everyFrame })
        val fourth = FrameChoice(smooth = false, budget)
        fourth.play(fps = 15, seconds = 2)
        assertTrue(!fourth.everyFrame)
        tiles.first().close()
        fourth.play(fps = 15, seconds = 2, start = false)
        assertTrue(fourth.everyFrame)
    }

    @Test
    fun aDecoderThatFailsOnEveryFrameGoesBackToKeyframes() {
        val budget = DecodeBudget(capacity = fullHd * 120)
        val choice = FrameChoice(smooth = false, budget)
        choice.play(fps = 15, seconds = 2)
        choice.failed()
        assertTrue(!choice.everyFrame)
        assertEquals(0, budget.used)
        // And stays there: the device said no.
        val taken = choice.play(fps = 15, seconds = 2)
        assertTrue(Next.StartAgain !in taken)
    }

    @Test
    fun aGridTileKeepsToKeyframesOnACodecTheDeviceHasNoBudgetFor() {
        val budget = DecodeBudget(capacity = fullHd * 120)
        // H.265 on a phone that decodes it in software only.
        val choice = FrameChoice(smooth = false) { codec -> budget.takeIf { codec == VideoCodec.H264 } }
        val taken = choice.play(fps = 15, seconds = 3, codec = VideoCodec.H265)
        assertEquals(taken.indices.map { if (it % 15 == 0) Next.Decode else Next.Skip }, taken)
        assertEquals(0, budget.used)
    }

    @Test
    fun withoutABudgetAGridTileKeepsToKeyframes() {
        val choice = FrameChoice(smooth = false, budget = null)
        val taken = choice.play(fps = 15, seconds = 3)
        assertEquals(taken.indices.map { if (it % 15 == 0) Next.Decode else Next.Skip }, taken)
    }

    @Test
    fun aViewThatMustShowEveryFrameDecodesThemAll() {
        val choice = FrameChoice(smooth = true, budget = null)
        assertEquals(List(30) { Next.Decode }, choice.play(fps = 15, seconds = 2))
    }

    @Test
    fun givesItsShareBackWhenClosed() {
        val budget = DecodeBudget(capacity = fullHd * 120)
        val choice = FrameChoice(smooth = true, budget)
        choice.play(fps = 15, seconds = 2)
        assertEquals(fullHd * 15, budget.used)
        choice.close()
        choice.close()
        assertEquals(0, budget.used)
    }

    @Test
    fun measuresTheFrameRateFromTimestamps() {
        val rate = FrameRate()
        assertNull(rate.add(0))
        for (frame in 1..9) assertNull(rate.add(frame * 9_000L))
        assertEquals(10, rate.add(90_000))
        // A jump back, as when a camera starts its clock again, starts the measure again.
        assertNull(rate.add(0))
    }

    /**
     * Gives [choice] [seconds] of a stream at [fps] with a keyframe every [keyframeEvery] frames, starting a
     * decoder at the first keyframe when [start], as the decoder does; the answer to each frame.
     */
    private fun FrameChoice.play(fps: Int, seconds: Int, start: Boolean = true, keyframeEvery: Int = fps, codec: VideoCodec = VideoCodec.H264): List<Next> {
        val first = clock
        return (0 until fps * seconds).map { index ->
            val keyframe = index % keyframeEvery == 0
            clock = first + index * 90_000L / fps
            next(VideoFrame(emptyList(), clock, keyframe, codec)).also { if (start && index == 0) started(1920, 1080) }
        }.also { clock += 90_000L / fps }
    }

    private var clock = 0L
}
