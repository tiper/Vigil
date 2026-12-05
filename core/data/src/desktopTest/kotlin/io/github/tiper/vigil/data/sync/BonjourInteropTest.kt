package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.sync.MdnsDiscovery
import io.github.tiper.vigil.sync.SyncAdvert
import io.github.tiper.vigil.sync.SyncDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Our mDNS against the system's (Bonjour on macOS, which iOS uses too). Needs `dns-sd`, so it
 * only runs with VIGIL_BONJOUR=1.
 */
class BonjourInteropTest {
    private val enabled = System.getenv("VIGIL_BONJOUR") == "1"

    @Test
    fun findsWhatBonjourAdvertises(): Unit = runBlocking {
        if (!enabled) return@runBlocking
        val register = ProcessBuilder("dns-sd", "-R", "bonjour-tv", "_vigil._tcp", "local", "40123", "id=bonjour-tv", "name=Bonjour TV", "pair=1").start()
        try {
            val found = withTimeout(15.seconds) {
                MdnsDiscovery(JvmMdnsSocket()).browse().first { services -> services.any { it.device.id == "bonjour-tv" } }
            }.first { it.device.id == "bonjour-tv" }
            assertEquals(SyncAdvert(SyncDevice("bonjour-tv", "Bonjour TV"), 40123, null, pairing = true), found.advert)
        } finally {
            register.destroy()
        }
    }

    @Test
    fun bonjourFindsWhatWeAdvertise(): Unit = runBlocking {
        if (!enabled) return@runBlocking
        val advertising = launch(Dispatchers.IO) { MdnsDiscovery(JvmMdnsSocket()).advertise(flowOf(SyncAdvert(SyncDevice("desktop-mdns", "Desk"), 40124, "abc", false))) }
        val lookup = ProcessBuilder("dns-sd", "-L", "desktop-mdns", "_vigil._tcp", "local").redirectErrorStream(true).start()
        try {
            val output = StringBuilder()
            // Ending dns-sd is what stops a read that would otherwise wait for ever.
            val deadline = launch(Dispatchers.IO) {
                delay(15.seconds)
                lookup.destroy()
            }
            withContext(Dispatchers.IO) {
                val reader = lookup.inputStream.bufferedReader()
                while ("name=Desk" !in output) output.appendLine(reader.readLine() ?: break)
            }
            deadline.cancel()
            assert("40124" in output && "group=abc" in output) { output }
        } finally {
            lookup.destroy()
            advertising.cancel()
        }
    }
}
