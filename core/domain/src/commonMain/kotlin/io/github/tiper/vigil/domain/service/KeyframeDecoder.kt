package io.github.tiper.vigil.domain.service

import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.video.VideoFrame

/** Turns single video keyframes into pictures, for watching streams nothing is showing. */
interface KeyframeDecoder {
    /** Whether this platform can; if not, [jpeg] always returns `null`. */
    val isAvailable: Boolean

    /** @return [keyframe] as a JPEG, or `null` if it can't be decoded. */
    suspend fun jpeg(keyframe: VideoFrame): ByteArray?

    /** [keyframe]'s brightness, where that's quicker to get than a whole picture; otherwise `null`. */
    suspend fun luma(keyframe: VideoFrame): LumaFrame? = null

    /**
     * [keyframe] for watching for motion: its brightness now, and its JPEG only if asked. Platforms
     * that can, decode it once for both; the rest decode it again for the JPEG. `null` if it can't be decoded.
     */
    suspend fun decode(keyframe: VideoFrame): Decoded? {
        val luma = luma(keyframe)
        return object : Decoded {
            override val luma = luma
            override suspend fun jpeg() = jpeg(keyframe)
        }
    }

    /** One decoded keyframe. */
    interface Decoded {
        /** Its brightness, as [KeyframeDecoder.luma] gives it. */
        val luma: LumaFrame?

        /** It as a JPEG, made when asked: most keyframes show nothing worth keeping. */
        suspend fun jpeg(): ByteArray?
    }
}
