package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Needs the fake camera (tools/fake-camera) running; skipped without it. Set VIGIL_FAKE_ONVIF to
 * its device service, e.g. http://localhost:8081/onvif/device_service.
 */
class FakeCameraPresetsTest {
    @Test
    fun listsAndGoesToPresets() = runBlocking {
        val device = System.getenv("VIGIL_FAKE_ONVIF") ?: return@runBlocking
        val onvif = OnvifClient(OnvifSoapClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient()))))
        val admin = Credentials("admin", "admin")
        val presets = onvif.presets(device, "main", admin)
        assertEquals(listOf("Front door", "Driveway", "Garden"), presets.map { it.name })
        onvif.goToPreset(device, "main", admin, presets[1].token)
    }

    @Test
    fun savesAndDeletesPresets() = runBlocking {
        val device = System.getenv("VIGIL_FAKE_ONVIF") ?: return@runBlocking
        val onvif = OnvifClient(OnvifSoapClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient()))))
        val admin = Credentials("admin", "admin")
        onvif.savePreset(device, "main", admin, "Back & side")
        val saved = onvif.presets(device, "main", admin).first { it.name == "Back &amp; side" || it.name == "Back & side" }
        onvif.deletePreset(device, "main", admin, saved.token)
        assertEquals(false, onvif.presets(device, "main", admin).any { it.token == saved.token })
    }

    /** Set VIGIL_FAKE_ONVIF_MEDIA2 to the device service of one started with `--media2-only`. */
    @Test
    fun readsCamerasWithOnlyTheNewerMediaService() = runBlocking {
        val device = System.getenv("VIGIL_FAKE_ONVIF_MEDIA2") ?: return@runBlocking
        val profiles = OnvifClient(OnvifSoapClient(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient())))).inspect(device, Credentials("admin", "admin")).profiles
        val main = profiles.first()
        assertEquals("main", main.token)
        assertEquals(1280 to 720, main.width to main.height)
        assertEquals(true, main.rtspUrl.orEmpty().endsWith("/main"))
        assertEquals(true, main.snapshotUrl.orEmpty().endsWith("/snapshot.jpg"))
        assertEquals(true, main.supportsPtz)
        assertEquals("vs1", main.videoSource)
    }
}
