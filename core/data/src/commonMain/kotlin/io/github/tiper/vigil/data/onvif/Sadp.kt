package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.DiscoveredDevice
import kotlin.time.Duration
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Multicasts [probe] to SADP's group and returns every reply received within [timeout], with the
 * address it came from: those sent back to the sender, and, where the platform can join the group,
 * those sent to the whole group, as some devices answer.
 */
internal expect suspend fun sadpProbe(probe: ByteArray, timeout: Duration): List<Pair<String, ByteArray>>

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
     * The devices in [replies], one per address, each found as `rtsp://` its address: detection
     * then finds its streams, trying Hikvision's paths first. Indoor stations (`DS-KH…`), the
     * intercom's screens, have no camera to show and are left out, as is anything else.
     */
    fun devices(replies: List<Pair<String, ByteArray>>): List<DiscoveredDevice> =
        replies.mapNotNull { (from, reply) -> parse(reply.decodeToString(), from) }.distinctBy { it.url }

    fun parse(reply: String, from: String): DiscoveredDevice? {
        val match = runCatching { XmlElement.parse(reply) }.getOrNull()?.takeIf { it.name == "ProbeMatch" } ?: return null
        fun field(name: String) = match.child(name)?.text?.trim()?.ifEmpty { null }
        if (field("DeviceDescription")?.startsWith(INDOOR_STATION, ignoreCase = true) == true) return null
        val address = field("IPv4Address")?.takeIf(::isIpv4) ?: from.takeIf(::isIpv4) ?: return null
        return DiscoveredDevice(
            url = "rtsp://$address",
            hardware = listOfNotNull("Hikvision", field("DeviceDescription")).joinToString(" "),
            needsActivation = field("Activated").equals("false", ignoreCase = true),
        )
    }

    private fun isIpv4(address: String): Boolean {
        val parts = address.split('.').map { it.toIntOrNull() ?: return false }
        return parts.size == 4 && parts.all { it in 0..255 } && parts.any { it != 0 }
    }
}
