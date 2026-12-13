package io.github.tiper.vigil.android.diagnostics

import android.net.NetworkCapabilities
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkKindsTest {
    @Test
    fun namesEachWayThroughByKind() {
        assertEquals("Wi-Fi, VPN", networkKinds { it == NetworkCapabilities.TRANSPORT_WIFI || it == NetworkCapabilities.TRANSPORT_VPN })
        assertEquals("mobile data", networkKinds { it == NetworkCapabilities.TRANSPORT_CELLULAR })
        assertEquals("other", networkKinds { false })
    }
}
