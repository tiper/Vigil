package io.github.tiper.vigil.data.remote

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import io.github.tiper.vigil.data.di.DataProviders
import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.repository.DefaultCameraFeedRepository
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Cameras on HTTPS with certificates nobody vouches for, as most have: each on this machine, with
 * one of its own made for the test.
 */
class CameraCertificateTest {
    private val feeds = DefaultCameraFeedRepository(
        CameraHttpDataSource(AuthenticatedHttpClients(DataProviders.provideHttpClient())),
        null,
        Dispatchers.IO,
        NetworkChanges.None,
    )
    private val servers = mutableListOf<TlsCamera>()

    @AfterTest
    fun stop() = servers.forEach { it.close() }

    private fun server(name: String? = null) = TlsCamera(name).also { servers += it }

    private fun TlsCamera.camera(id: String, certificate: String?) =
        Camera(CameraId(id), "Door", StreamSource.Snapshot("https://127.0.0.1:$port/still.jpg"), certificate = certificate)

    /** What the feed says once it has connected, or failed to. */
    private fun answer(camera: Camera): CameraFeed = runBlocking {
        withTimeout(20_000) { feeds.frames(camera).first { it !is CameraFeed.Connecting } }
    }

    private fun assertAsks(failure: FeedFailure, certificate: String, feed: CameraFeed) {
        val failed = assertIs<CameraFeed.Failed>(feed)
        assertEquals(failure, failed.failure)
        assertEquals(certificate, failed.certificate)
    }

    @Test
    fun aCameraFirstMetAsksWhetherToTrustItsCertificate() {
        val camera = server()
        assertAsks(FeedFailure.NewCertificate, camera.certificate, answer(camera.camera("1", certificate = null)))
    }

    @Test
    fun theTrustedCertificateConnectsWithoutAsking() {
        val camera = server()
        assertIs<CameraFeed.Frame>(answer(camera.camera("1", camera.certificate)))
        assertIs<CameraFeed.Frame>(answer(camera.camera("1", camera.certificate).copy(name = "Front door")))
    }

    @Test
    fun aChangedCertificateIsRefusedUntilTrustedAgain() {
        val before = server()
        val after = server()
        assertAsks(FeedFailure.ChangedCertificate, after.certificate, answer(after.camera("1", before.certificate)))
        assertIs<CameraFeed.Frame>(answer(after.camera("1", after.certificate)))
    }

    @Test
    fun anotherCamerasCertificateDoesNotCount() {
        val door = server()
        val garden = server()
        assertIs<CameraFeed.Frame>(answer(door.camera("door", door.certificate)))
        assertAsks(FeedFailure.NewCertificate, garden.certificate, answer(garden.camera("garden", certificate = null)))
        assertAsks(FeedFailure.ChangedCertificate, garden.certificate, answer(garden.camera("garden", door.certificate)))
    }

    @Test
    fun anMjpegStreamAsksAndPlaysOnceTrusted() {
        val camera = server()
        val stream = StreamSource.Mjpeg("https://127.0.0.1:${camera.port}/video")
        assertAsks(FeedFailure.NewCertificate, camera.certificate, answer(Camera(CameraId("1"), "Door", stream)))
        assertIs<CameraFeed.Frame>(answer(Camera(CameraId("1"), "Door", stream, certificate = camera.certificate)))
    }

    @Test
    fun aCertificateTheDeviceTrustsMustStillHaveTheCamerasName() = runBlocking {
        val named = server(name = "ip:127.0.0.1")
        val misnamed = server(name = "dns:camera.example")
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(KeyStore.getInstance("PKCS12").apply { load(null, null); servers.forEach { setCertificateEntry(it.certificate, it.x509) } })
        }.trustManagers.filterIsInstance<X509TrustManager>().first()
        suspend fun status(camera: TlsCamera, certificate: String?) =
            cameraHttpClient(cameraHttpEngine(certificate, trust)).use { it.get("https://127.0.0.1:${camera.port}/still.jpg").status }

        assertEquals(HttpStatusCode.OK, status(named, certificate = null))
        val refused = assertFailsWith<SSLPeerUnverifiedException> { status(misnamed, certificate = null) }
        assertNull(refused.refusedCertificate())
        assertEquals(HttpStatusCode.OK, status(misnamed, misnamed.certificate))
    }

    /** An HTTPS camera on 127.0.0.1 with a self-signed certificate made for it, which gives a still picture. */
    private class TlsCamera(name: String?) : AutoCloseable {
        private val folder: File = Files.createTempDirectory("vigil-tls").toFile()
        private val keys: KeyStore
        private val server: HttpsServer

        /** The SHA-256 of its certificate, in hex. */
        val certificate: String
        val x509 get() = keys.getCertificate("camera")
        val port: Int get() = server.address.port

        init {
            val store = File(folder, "camera.p12")
            val keytool = File(System.getProperty("java.home"), "bin/keytool").path
            val made = ProcessBuilder(
                keytool, "-genkeypair", "-alias", "camera", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=camera", "-validity", "2", "-storetype", "PKCS12",
                "-keystore", store.path, "-storepass", PASSWORD, "-keypass", PASSWORD,
                *name?.let { arrayOf("-ext", "san=$it") }.orEmpty(),
            ).redirectErrorStream(true).start()
            check(made.waitFor() == 0) { made.inputStream.bufferedReader().readText() }
            keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, PASSWORD.toCharArray()) } }
            certificate = MessageDigest.getInstance("SHA-256").digest(keys.getCertificate("camera").encoded).joinToString("") { "%02x".format(it) }
            val tls = SSLContext.getInstance("TLS").apply {
                init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, PASSWORD.toCharArray()) }.keyManagers, null, null)
            }
            server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                httpsConfigurator = HttpsConfigurator(tls)
                createContext("/still.jpg") { exchange ->
                    exchange.responseHeaders.add("Content-Type", "image/jpeg")
                    exchange.sendResponseHeaders(200, JPEG.size.toLong())
                    exchange.responseBody.use { it.write(JPEG) }
                }
                createContext("/video") { exchange ->
                    exchange.responseHeaders.add("Content-Type", "multipart/x-mixed-replace; boundary=frame")
                    exchange.sendResponseHeaders(200, 0)
                    exchange.responseBody.use { body ->
                        repeat(3) {
                            body.write("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${JPEG.size}\r\n\r\n".toByteArray())
                            body.write(JPEG)
                            body.write("\r\n".toByteArray())
                        }
                    }
                }
                start()
            }
        }

        override fun close() {
            server.stop(0)
            folder.deleteRecursively()
        }
    }

    private companion object {
        const val PASSWORD = "changeit"
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
    }
}
