package io.github.tiper.vigil.android.devicecamera

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AvcEncodersTest {
    private val chip = AvcEncoder("OMX.qcom.video.encoder.avc", software = false)
    private val software = AvcEncoder("OMX.google.h264.encoder", software = true)
    private val refused = mutableListOf<String>()

    private fun open(encoders: List<AvcEncoder>, vararg busy: AvcEncoder) =
        openFirst(chipFirst(encoders), onRefused = { encoder, _ -> refused += encoder.name }) { name ->
            if (busy.any { it.name == name }) throw IllegalStateException("Insufficient resources")
            name
        }

    @Test
    fun theChipsEncoderComesFirstEvenWhereThePhoneListsItLast() {
        val opened = open(listOf(software, chip))
        assertEquals(chip.name, opened.codec)
        assertEquals(chip, opened.encoder)
        assertEquals(emptyList(), refused)
    }

    @Test
    fun aSoftwareEncoderStandsInWhileTheChipsIsTaken() {
        val opened = open(listOf(chip, software), chip)
        assertEquals(software.name, opened.codec)
        assertTrue(opened.encoder.standsIn)
        assertEquals(listOf(chip.name), refused)
    }

    @Test
    fun oneThatWontStartLeavesTheOthersToTry() {
        val second = AvcEncoder("c2.qti.avc.encoder", software = false)
        val opened = open(listOf(chip, software, second))
        assertEquals(listOf(second.name, software.name), opened.others.map { it.name })
        // Still known to stand in, with the chip's no longer among them.
        assertTrue(opened.others.last().standsIn)
    }

    @Test
    fun theOnlyEncoderThereIsStandsInForNone() {
        assertFalse(open(listOf(software)).encoder.standsIn)
    }

    @Test
    fun noEncoderAtAllIsAFailure() {
        assertFailsWith<IOException> { open(emptyList()) }
        assertFailsWith<IOException> { open(listOf(chip, software), chip, software) }
    }
}
