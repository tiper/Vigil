package io.github.tiper.vigil.ui.feed

/**
 * Whether a decoding loop that has no frame coming still looks, now and then, for pictures its
 * decoder holds, as the last ones of paused footage. Once a few looks in a row find nothing, there
 * is nothing left, as no frame came since: it waits for the next frame alone, so that a camera
 * that's down or footage that's paused doesn't wake the decoding thread for nothing. Not thread-safe: one
 * per decoding loop.
 */
internal class IdleDrain {
    private var empty = 0

    /** Whether to wait for the next frame only for a while, to look for pictures in between. */
    val looking: Boolean get() = empty < LOOKS

    /** A look [found] pictures, or found none. */
    fun drained(found: Boolean) {
        empty = if (found) 0 else empty + 1
    }

    fun frameCame() {
        empty = 0
    }

    companion object {
        /** Looks in a row that find nothing before it stops: about a second on Android, time enough for a slow decoder's picture. */
        const val LOOKS = 20
    }
}
