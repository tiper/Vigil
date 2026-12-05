package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.tiper.vigil.domain.model.PictureOrientation

// Not reached: the desktop app decodes RTSP frames itself (VideoFrameView).
@Composable
internal actual fun PlatformVideoPlayer(
    url: String,
    certificate: String?,
    orientation: PictureOrientation,
    zoom: () -> Zoom,
    sound: PlayerSound?,
    grabber: PictureGrabber,
    onShowing: () -> Unit,
    onUntrusted: (String) -> Unit,
    modifier: Modifier,
) = UnsupportedPlayback(modifier)
