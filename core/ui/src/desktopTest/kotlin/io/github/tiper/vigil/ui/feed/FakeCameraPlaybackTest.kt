package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspTransport
import io.github.tiper.vigil.rtsp.VideoMedia
import java.io.File
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat

/**
 * Needs the native library (see [CodecTest]) and the fake camera (tools/fake-camera) running;
 * skipped without them. Set VIGIL_FAKE_RTSP to its RTSP address, e.g. rtsp://localhost:8654/main,
 * and VIGIL_PICTURE to a file to write what was drawn to.
 */
class FakeCameraPlaybackTest {
    @Test
    fun drawsTheCamera() = runBlocking {
        val url = System.getenv("VIGIL_FAKE_RTSP") ?: return@runBlocking
        if (!Codec.available) return@runBlocking
        val scope = CoroutineScope(Dispatchers.IO)
        val frames = RtspClient(url, connector = SocketConnector).media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }.shareIn(scope, SharingStarted.Lazily)
        var showing = false
        val scene = ImageComposeScene(640, 360, Density(1f)) {
            VideoFrameView(frames, PictureOrientation(), NoZoom, PictureGrabber(), { showing = true }, smooth = true, modifier = Modifier.fillMaxSize())
        }
        try {
            val started = TimeSource.Monotonic.markNow()
            var image = scene.render()
            while (!showing && started.elapsedNow() < 20.seconds) {
                delay(50)
                image = scene.render()
            }
            assertTrue(showing, "no picture")
            delay(500)
            image = scene.render()
            System.getenv("VIGIL_PICTURE")?.let { File(it).writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            val bitmap = Bitmap.makeFromImage(image)
            val colours = (0 until 640 step 16).flatMap { x -> (0 until 360 step 16).map { y -> bitmap.getColor(x, y) } }.toSet()
            assertTrue(colours.size > 8, "a flat picture")
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    private object SocketConnector : RtspConnector {
        override suspend fun connect(host: String, port: Int, secure: Boolean, certificate: String?): RtspTransport = withContext(Dispatchers.IO) {
            val socket = Socket(host, port)
            object : RtspTransport {
                private val input = socket.getInputStream()
                private val output = socket.getOutputStream()

                override suspend fun read(buffer: ByteArray, offset: Int, length: Int) = withContext(Dispatchers.IO) { input.read(buffer, offset, length) }

                override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) { output.write(bytes) }

                override fun close() = socket.close()
            }
        }
    }
}
