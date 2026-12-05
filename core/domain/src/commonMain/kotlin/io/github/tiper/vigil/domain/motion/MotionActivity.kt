package io.github.tiper.vigil.domain.motion

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.model.CameraId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter

/**
 * Every sign of motion as [MotionMonitor] sees it, for as long as it lasts: events are held back
 * to one every half minute, which is too coarse to record by.
 */
@Inject
@SingleIn(AppScope::class)
class MotionActivity {
    private val seen = MutableSharedFlow<CameraId>(extraBufferCapacity = 16)

    fun report(camera: CameraId) {
        seen.tryEmit(camera)
    }

    fun of(camera: CameraId): Flow<CameraId> = seen.filter { it == camera }
}
