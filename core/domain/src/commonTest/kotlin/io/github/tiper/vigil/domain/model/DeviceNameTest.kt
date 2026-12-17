package io.github.tiper.vigil.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceNameTest {
    @Test
    fun keepsTheNameTheDeviceWasGiven() =
        assertEquals("Kitchen phone", deviceName(given = "Kitchen phone", bluetooth = "HUAWEI Y7 2018", model = "LDN-L21"))

    @Test
    fun prefersTheBluetoothNameToAModelCode() =
        assertEquals("HUAWEI Y7 2018", deviceName(given = "LDN-L21", bluetooth = "HUAWEI Y7 2018", model = "LDN-L21"))

    @Test
    fun usesTheBluetoothNameWhereTheDeviceHasNone() {
        assertEquals("HUAWEI Y7 2018", deviceName(given = null, bluetooth = "HUAWEI Y7 2018", model = "LDN-L21"))
        assertEquals("HUAWEI Y7 2018", deviceName(given = " ", bluetooth = "HUAWEI Y7 2018", model = "LDN-L21"))
    }

    @Test
    fun fallsBackToTheModel() {
        assertEquals("LDN-L21", deviceName(given = "LDN-L21", bluetooth = null, model = "LDN-L21"))
        assertEquals("LDN-L21", deviceName(given = null, bluetooth = "", model = "LDN-L21"))
    }
}
