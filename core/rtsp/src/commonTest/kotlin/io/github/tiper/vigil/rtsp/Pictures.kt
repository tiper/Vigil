package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.VideoFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map

/** Only the camera's pictures, for tests about them: no sound is set up. */
internal fun RtspClient.pictures(): Flow<VideoFrame> = media(audio = false).filterIsInstance<VideoMedia>().map { it.frame }
