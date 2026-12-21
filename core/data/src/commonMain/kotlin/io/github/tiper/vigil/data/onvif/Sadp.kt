package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.DiscoveredDevice
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Hikvision's own discovery (SADP), which its cameras and recorders answer even with ONVIF turned
 * off, as it is out of the box.
 */
internal object Sadp {
    const val GROUP = "239.255.255.250"
    const val PORT = 37020
    private const val INDOOR_STATION = "DS-KH"

    @OptIn(ExperimentalUuidApi::class)
    fun probe(): String =
        """<?xml version="1.0" encoding="utf-8"?><Probe><Uuid>${Uuid.random().toString().uppercase()}</Uuid><Types>inquiry</Types></Probe>"""

    /**
     * The device that sent [reply] from [from], as `rtsp://` its address: adding it then looks for
     * its streams as for any RTSP camera. Indoor stations (`DS-KH…`), the intercom's screens, have
     * no camera to show and are left out, as is anything else.
     */
    fun parse(reply: String, from: String): DiscoveredDevice? {
        val match = runCatching { XmlElement.parse(reply) }.getOrNull()?.takeIf { it.name == "ProbeMatch" } ?: return null
        fun field(name: String) = match.child(name)?.text?.ifEmpty { null }
        val model = field("DeviceDescription")
        if (model?.startsWith(INDOOR_STATION, ignoreCase = true) == true) return null
        val address = field("IPv4Address")?.takeIf(::isIpv4) ?: from.takeIf(::isIpv4) ?: return null
        return DiscoveredDevice(
            url = "rtsp://$address",
            hardware = listOfNotNull("Hikvision", model).joinToString(" "),
            needsActivation = field("Activated").equals("false", ignoreCase = true),
        )
    }

    private fun isIpv4(address: String): Boolean {
        val parts = address.split('.')
        // A padded part, as in 001, would name the same device as another reply without it.
        if (parts.size != 4 || parts.any { part -> part.isEmpty() || part.length > 3 || part.length > 1 && part.first() == '0' || part.any { it !in '0'..'9' } }) return false
        val octets = parts.map(String::toInt)
        // From 224 on, the first octet is a group, reserved or broadcast address, never a device's.
        return octets.first() < 224 && octets.all { it <= 255 } && octets.any { it != 0 }
    }
}
