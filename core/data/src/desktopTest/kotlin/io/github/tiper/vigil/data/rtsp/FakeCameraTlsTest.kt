package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.VideoMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Needs the fake camera (tools/fake-camera) running with --rtsps-port; skipped without it. Set
 * VIGIL_FAKE_RTSPS to its address, e.g. rtsps://localhost:8655/main. With VIGIL_FAKE_TRUST, a trust
 * store holding its certificate, the camera plays on its own name, and is turned down on
 * VIGIL_FAKE_OTHER_NAME, the same camera under a name its certificate doesn't have.
 */
class FakeCameraTlsTest {
    private val url = System.getenv("VIGIL_FAKE_RTSPS")
    private val trust = System.getenv("VIGIL_FAKE_TRUST")

    private fun client(url: String, certificate: String? = null) =
        RtspClient(url, null, null, rtspConnector(Dispatchers.IO)!!, certificate = certificate)

    private suspend fun refused(url: String, certificate: String? = null): RtspException =
        assertFailsWith<RtspException> { client(url, certificate).media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }.take(1).toList() }
            .also { assertEquals(RtspException.Reason.Untrusted, it.reason) }

    private suspend fun assertPlays(client: RtspClient) = assertTrue(client.media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }.take(25).toList().first().isKeyframe)

    @Test
    fun trustedCameraPlaysOnlyOnItsOwnName() = runBlocking {
        if (url == null || trust == null) return@runBlocking
        System.setProperty("javax.net.ssl.trustStore", trust)
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        assertPlays(client(url))
        assertNotNull(refused(url.replace("localhost", System.getenv("VIGIL_FAKE_OTHER_NAME"))).certificate)
    }

    @Test
    fun unknownCameraPlaysOnlyWithItsCertificate() = runBlocking {
        if (url == null || trust != null) return@runBlocking
        val shown = assertNotNull(refused(url).certificate)
        assertEquals(64, shown.length)
        assertPlays(client(url, shown))
        assertEquals(shown, refused(url, "0".repeat(64)).certificate)
    }
}
