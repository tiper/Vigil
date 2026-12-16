package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.domain.diagnostics.FeedJournal
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import kotlin.concurrent.Volatile

/**
 * What the camera's notification says, and the rule it keeps: the service becomes a foreground one
 * only as it starts or as Vigil comes on screen, and every change after that is a plain update.
 * From the background, Android 11 and newer take each new foreground start as a fresh one, and take
 * the camera away from a service that already had it. Updates come from several coroutines and go
 * out one at a time, so that an older one never lands last.
 */
internal class CameraNotice(
    private val becomeForeground: (viewers: Int, interruption: DeviceCameraInterruption?) -> Unit,
    private val update: (viewers: Int, needsOpening: Boolean, interruption: DeviceCameraInterruption?) -> Unit,
) {
    /** How many were watching when it last said so, or `null` while it asks for Vigil to be opened. */
    @Volatile
    private var shown: Int? = 0

    /** What last stopped the camera, until the user has seen to it. */
    @Volatile
    private var interruption: DeviceCameraInterruption? = null

    /** The service starts, or Vigil came on screen: the one time it may become a foreground one. */
    @Synchronized
    fun start() = becomeForeground(shown ?: 0, interruption)

    @Synchronized
    fun viewers(count: Int) {
        if (count == shown) return
        shown = count
        FeedJournal.shared.record(FeedEvent.Viewers(count))
        update(count, false, interruption)
    }

    @Synchronized
    fun interrupted(by: DeviceCameraInterruption?) {
        if (by == interruption) return
        interruption = by
        update(shown ?: 0, shown == null, by)
    }

    /** The camera is kept from Vigil until it's on screen: the notification asks for that. */
    @Synchronized
    fun needsOpening() {
        shown = null
        update(0, true, interruption)
    }
}
