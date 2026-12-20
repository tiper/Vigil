package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.usecase.DiscoverOnvifDevicesUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class DiscoverOnvifDevicesUseCaseTest {

    private val onvif = DetectCameraStreamsUseCaseTest.FakeOnvif { error("No answer") }

    @Test
    fun aHikvisionAlsoAnsweringOnvifIsListedOnceAsTheOnvifDevice() = runTest {
        val overOnvif = DiscoveredDevice("http://192.0.2.64/onvif/device_service", name = "Front door")
        onvif.discovered = listOf(DiscoveredDevice("rtsp://192.0.2.64", hardware = "Hikvision DS-2CD2143G0-I"), overOnvif)
        assertEquals(listOf(overOnvif), DiscoverOnvifDevicesUseCase(onvif)())
    }

    @Test
    fun aHikvisionWithOnvifOffIsListedOnce() = runTest {
        val hikvision = DiscoveredDevice("rtsp://192.0.2.65", hardware = "Hikvision DS-7608NI-K2", needsActivation = true)
        onvif.discovered = listOf(hikvision, hikvision)
        assertEquals(listOf(hikvision), DiscoverOnvifDevicesUseCase(onvif)())
    }
}
