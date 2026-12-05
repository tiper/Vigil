package io.github.tiper.vigil.notifications

import io.github.tiper.vigil.di.AppGraph
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Starts what goes on for as long as the process does, while [allowed]: spotting motion and
 * recording. Every platform's entry point gets here once, most of them through its notifications.
 *
 * Sync is left to the first screen, in `App`. Android runs this in processes it starts for a
 * widget or after a restart too, where sync would hold connections to paired devices with nobody
 * looking.
 */
fun AppGraph.startBackgroundWork(allowed: Flow<Boolean> = flowOf(true)) {
    motionMonitor.start(appScope, allowed)
    footageRecorder.start(appScope, allowed)
}
