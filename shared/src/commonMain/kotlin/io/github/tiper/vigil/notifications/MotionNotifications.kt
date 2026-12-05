package io.github.tiper.vigil.notifications

import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Starts motion detection and recording, while [allowed], and hands every event to [post], which shows a system notification
 * when Vigil isn't in front (the in-app banner covers the rest). While the app lock is on, events
 * come without their picture, which would show on the lock screen.
 */
internal fun AppGraph.forEachMotionEvent(
    allowed: Flow<Boolean> = flowOf(true),
    post: suspend (MotionEvent) -> Unit,
) {
    startBackgroundWork(allowed)
    appScope.launch {
        motionMonitor.alerts.collect { event ->
            // A notification that can't be shown shouldn't stop the next one.
            catching { post(if (appLock.isEnabled.first()) event.withoutPicture() else event) }
        }
    }
}

@OptIn(ExperimentalTime::class)
private fun MotionEvent.withoutPicture() = MotionEvent(id, cameraId, cameraName, at, jpeg = null, orientation, detection = detection)
