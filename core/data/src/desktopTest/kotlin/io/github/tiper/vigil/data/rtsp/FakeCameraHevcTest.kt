package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.Fmp4
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.VideoMedia
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.pictureSize
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Needs the fake camera (tools/fake-camera) running; skipped without it. Set VIGIL_FAKE_HEVC to
 * its H.265 address, e.g. rtsp://localhost:8654/hevc. With VIGIL_HEVC_MP4 set, also writes the
 * stream there as fragmented MP4, the way the relay serves it, to check with ffmpeg.
 */
class FakeCameraHevcTest {
    @Test
    fun receivesH265() = runBlocking {
        val url = System.getenv("VIGIL_FAKE_HEVC") ?: return@runBlocking
        val frames = RtspClient(url, null, null, rtspConnector(Dispatchers.IO)!!).media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }.take(25).toList()
        assertTrue(frames.all { it.codec == VideoCodec.H265 })
        val first = frames.first()
        assertTrue(first.isKeyframe)
        val sets = first.parameterSets!!
        assertEquals(1280 to 720, pictureSize(VideoCodec.H265, sets[1]))

        val out = System.getenv("VIGIL_HEVC_MP4") ?: return@runBlocking
        File(out).outputStream().use { file ->
            file.write(Fmp4.initSegment(VideoCodec.H265, sets))
            frames.zipWithNext().forEachIndexed { i, (frame, next) ->
                file.write(Fmp4.fragment(i + 1, frame.timestamp, (next.timestamp - frame.timestamp).toInt(), frame))
            }
        }
    }
}
