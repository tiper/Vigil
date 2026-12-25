package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.domain.model.Credentials
import kotlin.test.Test
import kotlin.test.assertEquals

class UrlCredentialsTest {
    private val camera = CameraEntity(id = "yi", name = "Yi Dome", protocol = CameraEntity.Protocol.Rtsp, url = "rtsp://10.0.0.5:8554/ch0_0.h264")

    @Test
    fun splitsCredentialsFromAddresses() {
        assertEquals(
            "rtsp://10.0.0.5:554/live" to Credentials("admin", "p@ss:word"),
            splitCredentials("rtsp://admin:p%40ss%3Aword@10.0.0.5:554/live"),
        )
        assertEquals("http://cam/a.jpg" to Credentials("admin", ""), splitCredentials("http://admin@cam/a.jpg"))
        assertEquals("rtsp://cam/x" to Credentials("admin", "100%"), splitCredentials("rtsp://admin:100%@cam/x"))
    }

    @Test
    fun leavesOtherAddressesAlone() {
        assertEquals("rtsp://cam/a@b" to null, splitCredentials("rtsp://cam/a@b"))
        assertEquals("http://cam/a?mail=me@home" to null, splitCredentials("http://cam/a?mail=me@home"))
        assertEquals("not an address" to null, splitCredentials("not an address"))
        assertEquals(camera, camera.withCredentialsOutOfUrls())
    }

    @Test
    fun movesThemToTheCamerasCredentials() {
        val moved = camera.copy(url = "rtsp://admin:secret@10.0.0.5:8554/ch0_0.h264", previewUrl = "rtsp://admin:secret@10.0.0.5:8554/ch0_1.h264")
            .withCredentialsOutOfUrls()

        assertEquals("rtsp://10.0.0.5:8554/ch0_0.h264", moved.url)
        assertEquals("rtsp://10.0.0.5:8554/ch0_1.h264", moved.previewUrl)
        assertEquals("admin" to "secret", moved.username to moved.password)
    }

    @Test
    fun aStoredPasswordWins() {
        val moved = camera.copy(url = "rtsp://old:stale@cam/x", username = "admin", password = "secret").withCredentialsOutOfUrls()

        assertEquals("rtsp://cam/x", moved.url)
        assertEquals("admin" to "secret", moved.username to moved.password)
    }

    @Test
    fun aMissingPasswordComesFromTheAddress() {
        val moved = camera.copy(url = "rtsp://admin:secret@cam/x", username = "admin").withCredentialsOutOfUrls()

        assertEquals("secret", moved.password)
    }

    @Test
    fun aNamePastedWithItsPasswordLosesIt() {
        val named = camera.copy(name = "rtsp://admin:hunter22@192.0.2.5/live 1", group = "rtsp://admin:hunter22@192.0.2.5/live", username = "admin", password = "hunter22").withCredentialsOutOfUrls()
        assertEquals("192.0.2.5 1" to "192.0.2.5", named.name to named.group)
        assertEquals("admin" to "hunter22", named.username to named.password)
    }

    @Test
    fun aNameThatKeptAQuerysPasswordLosesIt() {
        val named = camera.copy(name = "192.0.2.5?user=admin&pwd=hunter22", group = "Garden").withCredentialsOutOfUrls()
        assertEquals("192.0.2.5" to "Garden", named.name to named.group)
    }
}
