package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraLens.Back
import io.github.tiper.vigil.domain.model.DeviceCameraLens.Front
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.LightLevel
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceCameraControlsTest {
    private val big = DeviceCameraMode(1920, 1080, 30)
    private val small = DeviceCameraMode(1280, 720, 30)
    private val modes = mapOf(Back to listOf(big, small), Front to listOf(small))

    private fun controls(
        lens: DeviceCameraLens = Back,
        wanted: DeviceCameraMode = big,
        everyLens: Boolean = true,
        dimmable: Boolean = false,
    ) = DeviceCameraControls(
        lens,
        wanted,
        everyLens,
        hasLight = { it == Back },
        dimmableLight = { dimmable },
        lensModes = { modes.getValue(it) },
    )

    @Test
    fun offersWhatTheLensHas() {
        val controls = controls()
        assertEquals("back", controls.lens.value.value)
        assertTrue(controls.lens.offered.value)
        assertTrue(controls.light.offered.value)
        assertEquals(listOf(big, small), controls.modesOnOffer.value)
        assertEquals("1920x1080@30,1280x720@30", controls.modes.value.value)
        assertEquals(setOf("1920x1080@30", "1280x720@30"), controls.mode.values.value)
        assertEquals("1920x1080@30", controls.mode.value.value)

        controls.offer(Front)
        assertFalse(controls.light.offered.value)
        assertEquals(listOf(small), controls.modesOnOffer.value)
        assertEquals(setOf("1280x720@30"), controls.mode.values.value)
    }

    @Test
    fun aDeviceWithOneLensDoesNotOfferTheChoice() {
        assertFalse(controls(everyLens = false).lens.offered.value)
    }

    @Test
    fun theLightStaysWithItsLens() {
        val controls = controls()
        controls.light.value.value = "on"
        controls.offer(Back)
        assertTrue(controls.lightOn)
        controls.lensChosen(Front)
        assertFalse(controls.lightOn)
        assertEquals("front", controls.lens.value.value)
    }

    @Test
    fun whatStreamsIsWhatViewersSeeChosen() {
        // The front lens has no 1080p: it streams the nearest it has.
        val controls = controls(lens = Front)
        assertEquals("1280x720@30", controls.mode.value.value)
        controls.streaming(small)
        assertNull(controls.viewersMode("1280x720@30"))
        assertEquals(big, controls.viewersMode("1920x1080@30"))
        assertNull(controls.viewersMode("big"))

        // A lens that can't be asked offers nothing, but still says how it streams.
        val unknown = DeviceCameraControls(Back, big, true, hasLight = { false }, dimmableLight = { false }, lensModes = { emptyList() })
        unknown.streaming(DeviceCameraMode(640, 480, 15))
        assertEquals(setOf("640x480@15"), unknown.mode.values.value)
    }

    @Test
    fun viewersAndTheDeviceChangingLensesAtOnceLeaveOneLensOffered() {
        val controls = controls()
        repeat(200) {
            val viewer = thread { controls.offer(Front) }
            val device = thread { controls.lensChosen(Back) }
            viewer.join()
            device.join()
            val lens = if (controls.light.offered.value) Back else Front
            assertEquals(modes.getValue(lens), controls.modesOnOffer.value)
            assertEquals(modes.getValue(lens).map { it.toString() }.toSet(), controls.mode.values.value)
        }
    }

    @Test
    fun brightnessIsOnlyOfferedByALightThatCanBeDimmed() {
        assertFalse(controls().brightness.offered.value)

        val dimmable = controls(dimmable = true)
        assertTrue(dimmable.brightness.offered.value)
        // It starts faint, so turning it on doesn't light the whole room.
        assertEquals("faint", dimmable.brightness.value.value)
        assertEquals(LightLevel.Faint, dimmable.lightLevel)

        // The front lens has no light here, so there's no brightness to offer either.
        dimmable.offer(Front)
        assertFalse(dimmable.brightness.offered.value)
    }
}
