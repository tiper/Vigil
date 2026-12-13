package io.github.tiper.vigil.feature.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals

class KeepRunningPromptsTest {
    @Test
    fun nothingIsAskedWhileTheCameraIsOff() {
        assertEquals(
            KeepRunningPrompts(battery = false, makerList = false),
            KeepRunningPrompts.of(cameraOn = false, batteryAllowed = false, hasMakerList = true, makerListChecked = false),
        )
    }

    @Test
    fun bothAreAskedOnAMakerWithAList() {
        assertEquals(
            KeepRunningPrompts(battery = true, makerList = true),
            KeepRunningPrompts.of(cameraOn = true, batteryAllowed = false, hasMakerList = true, makerListChecked = false),
        )
    }

    @Test
    fun theBatteryAskGoesOnceTheSystemAllowsIt() {
        assertEquals(
            KeepRunningPrompts(battery = false, makerList = true),
            KeepRunningPrompts.of(cameraOn = true, batteryAllowed = true, hasMakerList = true, makerListChecked = false),
        )
    }

    @Test
    fun theMakersListGoesOnceTheUserSaysItsDone() {
        assertEquals(
            KeepRunningPrompts(battery = true, makerList = false),
            KeepRunningPrompts.of(cameraOn = true, batteryAllowed = false, hasMakerList = true, makerListChecked = true),
        )
    }

    @Test
    fun aMakerWithoutAListOnlyGetsTheBatteryAsk() {
        assertEquals(
            KeepRunningPrompts(battery = true, makerList = false),
            KeepRunningPrompts.of(cameraOn = true, batteryAllowed = false, hasMakerList = false, makerListChecked = false),
        )
    }
}
