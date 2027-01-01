package io.github.tiper.vigil.ui.motion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.Uuid

@OptIn(ExperimentalTestApi::class)
class EventThumbnailTest {
    /** As when a row scrolls away and back: its picture isn't read from the disk again. */
    @Test
    fun aRowThatComesBackDoesNotReadItsPictureAgain() = runComposeUiTest {
        val event = MotionEvent(Uuid.random().toString(), CameraId("garden"), "Garden", Instant.fromEpochSeconds(0), jpeg = null, hasPicture = true)
        val jpeg = jpeg(640, 360)
        var loads = 0
        var shown by mutableStateOf(true)
        var side = 0
        setContent {
            side = with(LocalDensity.current) { 112.dp.roundToPx() }
            if (shown) {
                EventThumbnail(event, 112.dp) {
                    loads++
                    jpeg
                }
            }
        }
        // Decoded off the main thread, which waiting for idle doesn't wait for.
        waitUntil { ThumbnailMemory.Shared[event.id, side] != null }
        shown = false
        waitForIdle()
        shown = true
        waitForIdle()
        assertEquals(1, loads)
    }

    /** Skia decodes a PNG only in full, which would hold megabytes a row once kept. */
    @Test
    fun aPictureDecodedInFullIsShownButNotKept() = runComposeUiTest {
        val event = MotionEvent(Uuid.random().toString(), CameraId("garden"), "Garden", Instant.fromEpochSeconds(0), jpeg = picture(1920, 1080, "png"), hasPicture = true)
        var side = 0
        setContent {
            side = with(LocalDensity.current) { 112.dp.roundToPx() }
            EventThumbnail(event, 112.dp) { null }
        }
        // Decoded off the main thread, which waiting for idle doesn't wait for. White once it's shown.
        waitUntil(timeoutMillis = 5_000) { onRoot().captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] } == Color.White }
        assertNull(ThumbnailMemory.Shared[event.id, side])
    }

    /** One decoded at an eighth, as Skia does a camera's JPEG, is kept though still twice as big as asked. */
    @Test
    fun aShrunkCameraPictureIsKept() = runComposeUiTest {
        val event = MotionEvent(Uuid.random().toString(), CameraId("garden"), "Garden", Instant.fromEpochSeconds(0), jpeg = jpeg(1920, 1080), hasPicture = true)
        var side = 0
        setContent {
            side = with(LocalDensity.current) { 112.dp.roundToPx() }
            EventThumbnail(event, 112.dp) { null }
        }
        waitUntil(timeoutMillis = 5_000) { ThumbnailMemory.Shared[event.id, side] != null }
    }

    private fun jpeg(width: Int, height: Int): ByteArray = picture(width, height, "jpeg")

    private fun picture(width: Int, height: Int, format: String): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = java.awt.Color.WHITE
            fillRect(0, 0, width, height)
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, format, it) }.toByteArray()
    }
}
