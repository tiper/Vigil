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
     * [keyframe] for watching for motion: its brightness, shown to [wantsPicture], and its JPEG only
     * if that says so, as few keyframes are worth keeping. Platforms that can, decode it once for both;
     * the rest decode it again for the JPEG. [wantsPicture] is asked exactly once when the result has a
     * brightness, and never when it hasn't: where the brightness can't be had on its own, the JPEG is
     * made to read it from instead. `null` if it can't be decoded.
     */
    suspend fun decode(keyframe: VideoFrame, wantsPicture: (LumaFrame) -> Boolean): Decoded? {
        val luma = luma(keyframe) ?: return jpeg(keyframe)?.let { Decoded(null, it) }
        return Decoded(luma, if (wantsPicture(luma)) jpeg(keyframe) else null)
    }

    /** One decoded keyframe: its [luma] as [KeyframeDecoder.luma] gives it, and its [jpeg] if made. */
    class Decoded(val luma: LumaFrame?, val jpeg: ByteArray?)
}
