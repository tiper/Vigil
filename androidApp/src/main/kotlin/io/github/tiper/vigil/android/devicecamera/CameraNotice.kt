package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.domain.diagnostics.FeedJournal
import kotlin.concurrent.Volatile

/**
 * What the camera's notification says, and the rule it keeps: the service becomes a foreground one
 * only as it starts or as Vigil comes on screen, and every change after that is a plain update.
 * From the background, Android 11 and newer take each new foreground start as a fresh one, and take
 * the camera away from a service that already had it.
 */
internal class CameraNotice(
    private val becomeForeground: (viewers: Int) -> Unit,
    private val update: (viewers: Int, needsOpening: Boolean) -> Unit,
) {
    /** How many were watching when it last said so, or `null` while it asks for Vigil to be opened. */
    @Volatile
    private var shown: Int? = 0

    /** The service starts, or Vigil came on screen: the one time it may become a foreground one. */
    fun start() = becomeForeground(shown ?: 0)

    fun viewers(count: Int) {
        if (count == shown) return
        shown = count
        FeedJournal.shared.record(FeedEvent.Viewers(count))
        update(count, false)
    }

    /** The camera is kept from Vigil until it's on screen: the notification asks for that. */
    fun needsOpening() {
        shown = null
        update(0, true)
    }
}
