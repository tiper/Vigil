package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.AudioFrame
import io.github.tiper.vigil.rtsp.MediaTracks
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspProbe
import io.github.tiper.vigil.rtsp.VideoMedia
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

/**
 * Needs a device being a camera (Settings › Use this device as a camera); skipped without one.
 * Set VIGIL_DEVICE_CAMERA to its address with the sign-in, e.g. rtsp://vigil:password@192.168.1.20:8554/camera.
 * For an emulator, forward the port first: `adb forward tcp:8554 tcp:8554`, then use 127.0.0.1.
 * Set VIGIL_DEVICE_CAMERA_SOUND as well when sound is turned on.
 */
class DeviceCameraStreamTest {
    private val url: String? = System.getenv("VIGIL_DEVICE_CAMERA")
    private val connector = rtspConnector(Dispatchers.IO)!!

    @Test
    fun vigilPlaysADeviceThatIsACamera() = runBlocking {
        val url = url ?: return@runBlocking
        assertIs<RtspProbe.Video>(RtspClient(url, connector = connector).probe())
        val frames = RtspClient(url, connector = connector).media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }.take(45).toList()

        assertTrue(frames.first().isKeyframe)
        assertTrue(frames.all { it.codec == VideoCodec.H264 })
        assertTrue(frames.first().parameterSets != null)
        assertTrue(frames.zipWithNext().all { (a, b) -> b.timestamp > a.timestamp })
        val seconds = (frames.last().timestamp - frames.first().timestamp) / 90_000.0
        println("Device camera: ${frames.size} pictures in $seconds s, ${frames.count { it.isKeyframe }} keyframes")
    }

    @Test
    fun itsSoundPlaysToo() = runBlocking {
        val url = url ?: return@runBlocking
        System.getenv("VIGIL_DEVICE_CAMERA_SOUND") ?: return@runBlocking
        val media = RtspClient(url, connector = connector).media().take(120).toList()

        assertIs<AudioFormat.Aac>((media.first() as MediaTracks).audio)
        assertTrue(media.count { it is AudioFrame } > 20, "${media.count { it is AudioFrame }} pieces of sound")
        assertTrue(media.any { it is VideoMedia })
    }

    @Test
    fun aWrongPasswordIsRefused() = runBlocking {
        val url = url ?: return@runBlocking
        val address = "rtsp://" + url.substringAfter('@')
        val error = assertFailsWith<RtspException> { RtspClient(address, "vigil", "not-the-password", connector).media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }.take(1).toList() }
        assertEquals(RtspException.Reason.Unauthorized, error.reason)
        assertEquals(RtspProbe.Unauthorized, RtspClient(address, connector = connector).probe())
    }
}
