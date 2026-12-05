package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.coroutines.flow.Flow

// Not reached: here RTSP goes to a platform player (the relay) instead of frames.
@Composable
internal actual fun VideoFrameView(
    frames: Flow<VideoFrame>,
    orientation: PictureOrientation,
    zoom: () -> Zoom,
    grabber: PictureGrabber,
    onPicture: () -> Unit,
    smooth: Boolean,
    modifier: Modifier,
) = UnsupportedPlayback(modifier)
