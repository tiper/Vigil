package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_hint
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_no_picture
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class MotionZonesTest {
    private fun jpeg(width: Int, height: Int): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), "jpeg", it) }.toByteArray()

    private fun assertSays(text: StringResource, picture: ByteArray?) = runComposeUiTest {
        val owner = object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                MotionZonesScreen(CameraForm(), picture = { picture }, onChangeForm = {}, onClose = {})
            }
        }
        // The squares come with the picture, or with the lack of one.
        waitUntil(timeoutMillis = 10_000) { onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(runBlocking { getString(text) }).assertExists()
    }

    @Test
    fun paintsOverTheCamerasPicture() = assertSays(Res.string.motion_zones_hint, jpeg(64, 36))

    @Test
    fun saysWhenThereIsNoPicture() {
        assertSays(Res.string.motion_zones_no_picture, null)
        assertSays(Res.string.motion_zones_no_picture, byteArrayOf(1, 2, 3))
    }

    @Test
    fun aPictureThatCannotBeDecodedIsNoPicture() {
        // Its header is good, but its data asks for Huffman tables it doesn't have.
        val damaged = jpeg(64, 36).also { bytes ->
            val scan = (0 until bytes.size - 1).first { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xDA.toByte() }
            bytes[scan + 6] = 0x33
        }
        assertSays(Res.string.motion_zones_no_picture, damaged)
    }

    @Test
    fun aPictureBiggerThan8KIsNoPicture() = assertSays(Res.string.motion_zones_no_picture, jpeg(7680, 4321))
}
