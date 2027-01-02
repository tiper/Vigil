package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DeviceCameraMode
import kotlin.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/**
 * Whether anything wants the camera: viewers of the [whole] stream or the [small] one, or [stills]
 * being fetched. That nobody wants it is told only after [restingAfter], so one that comes back doesn't wait.
 */
@OptIn(ExperimentalCoroutinesApi::class) // transformLatest
internal fun cameraWanted(whole: Flow<Int>, small: Flow<Int>, stills: Flow<Int>, restingAfter: Duration): Flow<Boolean> =
    combine(whole, small, stills) { whole, small, stills -> whole + small + stills > 0 }
        .distinctUntilChanged()
        .transformLatest { wanted ->
            if (!wanted) delay(restingAfter)
            emit(wanted)
        }

/**
 * Whether the camera runs: at first until [streaming] says in which mode, so viewers can be told
 * at once, then as [wanted] says, starting from [wantedNow] rather than after a rest.
 */
internal fun cameraAwake(streaming: Flow<DeviceCameraMode?>, wanted: Flow<Boolean>, wantedNow: () -> Boolean): Flow<Boolean> =
    flow {
        emit(true)
        streaming.filterNotNull().first()
        emitAll(wanted.onStart { emit(wantedNow()) })
    }.distinctUntilChanged()
