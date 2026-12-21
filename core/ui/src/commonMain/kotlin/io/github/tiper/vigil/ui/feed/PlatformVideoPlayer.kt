package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.feed_rtsp_unsupported
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.ui.window.LocalCovered
import org.jetbrains.compose.resources.stringResource

/**
 * Plays a stream the shared code can't decode (RTSP), without controls. Silent unless [sound] is
 * given: then the player reports a sound track and plays it while [PlayerSound.on].
 *
 * @param grabber given the means to read the current picture while this is showing.
 * @param certificate the only one to accept from the camera, if any.
 * @param onShowing told once there's something to see, whether a picture or why there's none.
 * @param onUntrusted told what the camera showed when its certificate was refused.
 */
@Composable
internal expect fun PlatformVideoPlayer(
    url: String,
    certificate: String?,
    orientation: PictureOrientation,
    zoom: () -> Zoom,
    sound: PlayerSound?,
    grabber: PictureGrabber,
    onShowing: () -> Unit,
    onUntrusted: (String) -> Unit,
    modifier: Modifier = Modifier,
)

/**
 * Sound for a camera that a platform player receives itself (the relay, in browsers), where the
 * camera's sound never reaches the shared code.
 *
 * @param onAvailable called once the player finds a sound track; may be called from any thread.
 */
data class PlayerSound(val on: Boolean, val onAvailable: () -> Unit)

/** Off under the app lock's cover, as [AudioPlayer] is. */
@Composable
internal fun PlayerSound.silentWhileCovered(): PlayerSound = if (LocalCovered.current) copy(on = false) else this

@Composable
internal fun UnsupportedPlayback(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        FeedMessage(stringResource(Res.string.feed_rtsp_unsupported))
    }
}
