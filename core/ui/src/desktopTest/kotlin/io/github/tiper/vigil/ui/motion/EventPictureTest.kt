package io.github.tiper.vigil.ui.motion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class EventPictureTest {
    /** As when a happening's latest event moves on: its row mustn't keep the last one's picture. */
    @Test
    fun anotherEventShowsItsOwnPicture() = runComposeUiTest {
        var event by mutableStateOf(event("a"))
        var shown: String? = null
        setContent { shown = eventPicture(event) { it.id.encodeToByteArray() }.value.jpeg?.decodeToString() }
        waitForIdle()
        assertEquals("a", shown)

        event = event("b")
        waitForIdle()
        assertEquals("b", shown)
    }

    /** One whose picture can't be read isn't shown as still on its way. */
    @Test
    fun aPictureThatCantBeReadIsNoLongerLoading() = runComposeUiTest {
        var picture: EventPicture? = null
        setContent { picture = eventPicture(event("a")) { null }.value }
        waitForIdle()
        assertEquals(null, picture?.jpeg)
        assertFalse(picture!!.loading)
    }

    private fun event(id: String) =
        MotionEvent(id = id, cameraId = CameraId("garden"), cameraName = "Garden", at = Instant.fromEpochSeconds(0), jpeg = null, hasPicture = true)
}
