package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.video.VideoFrame

/** The player here takes a whole stream and gives no pictures back. */
actual val platformKeyframeDecoder: KeyframeDecoder = object : KeyframeDecoder {
    override val isAvailable = false

    override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = null
}
