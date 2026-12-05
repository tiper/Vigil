package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toSet
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

/**
 * Needs the fake camera (tools/fake-camera) running; skipped without it. Set VIGIL_FAKE_ONVIF to
 * its device service, e.g. http://localhost:8081/onvif/device_service. Its first motion event
 * comes 20 seconds after subscribing.
 */
class FakeCameraEventsTest {
    private val onvif = OnvifClient(OnvifSoapClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient { install(HttpTimeout) { socketTimeoutMillis = 15_000 } }))))
    private val admin = Credentials("admin", "admin")

    @Test
    fun receivesMotionAndFindsASnapshot() = runBlocking {
        val device = System.getenv("VIGIL_FAKE_ONVIF") ?: return@runBlocking
        withTimeout(40.seconds) { onvif.detections(device, admin).first() }
        assertNotNull(onvif.snapshotUri(device, "main", admin))
    }

    /** With --people and --vehicles, which it then takes in turn with motion. */
    @Test
    fun saysWhatItSeesAndThenSeesIt() = runBlocking {
        val device = System.getenv("VIGIL_FAKE_ONVIF") ?: return@runBlocking
        val kinds = onvif.detectionKinds(device, admin)
        assertTrue(Detection.Motion in kinds, kinds.toString())
        val seen = withTimeout(20.seconds * (kinds.size + 1)) { onvif.detections(device, admin).take(kinds.size).toSet() }
        assertEquals(kinds, seen)
    }
}
