package io.github.tiper.vigil.notifications

import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Starts motion detection and recording, while [allowed], and hands every event to [post], which shows a system notification
 * when Vigil isn't in front (the in-app banner covers the rest). While the app lock is on, events
 * come without their picture, which would show on the lock screen, and turning it on calls [removePictures]
 * for those already posted. The two never run at once.
 */
internal fun AppGraph.forEachMotionEvent(
    allowed: Flow<Boolean> = flowOf(true),
    removePictures: () -> Unit = {},
    post: suspend (MotionEvent) -> Unit,
) {
    startBackgroundWork(allowed)
    // One at a time, so a picture checked just before the lock was turned on isn't posted after the removal.
    val posting = Mutex()
    appScope.launch { appLock.turnedOn.collect { posting.withLock { catching { removePictures() } } } }
    appScope.launch {
        motionMonitor.alerts.collect { event ->
            // A notification that can't be shown shouldn't stop the next one.
            posting.withLock { catching { post(if (appLock.isEnabled.first()) event.withoutPicture() else event) } }
        }
    }
}

@OptIn(ExperimentalTime::class)
private fun MotionEvent.withoutPicture() = MotionEvent(id, cameraId, cameraName, at, jpeg = null, orientation, detection = detection)
