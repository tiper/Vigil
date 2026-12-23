package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PixelBudgetTest {
    @Test
    fun allowsPicturesUpTo8K() {
        assertTrue(fitsPixelBudget(7680, 4320))
        assertTrue(fitsPixelBudget(4320, 7680))
        assertFalse(fitsPixelBudget(7680, 4321))
    }

    @Test
    fun refusesTheBiggestSizeAJpegCanClaim() {
        // 65535² overflows an Int.
        assertFalse(fitsPixelBudget(65535, 65535))
    }

    @Test
    fun aKeyframeClaimsTheBiggestPictureOfAnyOfItsSps() {
        // The decoder is given every one, and the PPS picks which it uses.
        val frame = VideoFrame(listOf(sps720p, sps30000, pps, idr), timestamp = 0, isKeyframe = true)
        assertEquals(30000 to 30000, frame.biggestPicture())
        assertEquals(1280 to 720, VideoFrame(listOf(sps720p, pps, idr), timestamp = 0, isKeyframe = true).biggestPicture())
    }

    @Test
    fun aKeyframeWhoseLaterSpsGrowsPastTheBudgetIsCheckedAgain() {
        val sets = ParameterSets()
        assertNotNull(sets.changed(keyframe(sps720p, sps720p)))
        assertNotNull(sets.changed(keyframe(sps720p, sps30000)))
    }

    @Test
    fun aStreamRefusedForALaterSpsComesBackWhenThatSpsShrinks() {
        val sets = ParameterSets()
        assertNotNull(sets.changed(keyframe(sps720p, sps30000)))
        assertNotNull(sets.changed(keyframe(sps720p, sps720p)))
        assertNull(sets.changed(keyframe(sps720p, sps720p)))
    }

    @Test
    fun anEmptyUnitInAKeyframeIsLeftOut() {
        // A recording keeps whatever units it was given, empty ones too.
        val frame = VideoFrame(listOf(sps720p, pps, ByteArray(0), idr), timestamp = 0, isKeyframe = true)
        assertEquals(1280 to 720, frame.biggestPicture())
        val sets = ParameterSets()
        assertNotNull(sets.changed(frame))
        assertNull(sets.changed(frame))
    }

    private fun keyframe(vararg sps: ByteArray) = VideoFrame(sps.toList() + listOf(pps, idr), timestamp = 0, isKeyframe = true)

    private val sps720p = hex("6742c01fd9005005bb011000000300100000030140f1832480")

    /** The same SPS, its size changed to 30000 × 30000. */
    private val sps30000 = hex("6742c01fd9000753003a9ec044000003000400000300503c60c920")
    private val pps = hex("68ce3c80")
    private val idr = hex("65888400")

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
