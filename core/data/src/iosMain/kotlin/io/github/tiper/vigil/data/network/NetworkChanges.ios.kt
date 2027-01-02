package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.PlatformContext
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.darwin.dispatch_queue_create

/**
 * The device's addresses, looked at when iOS says its network path changed and a few seconds after,
 * as the new address can come late, and every half minute for a new address iOS doesn't call a
 * change, as on the same Wi-Fi. A path can change with the addresses staying the same, as when a
 * network's cost does: that is no change.
 */
internal actual fun networkChanges(context: PlatformContext): NetworkChanges = addressChanges(checksAround(pathUpdates()))

@OptIn(ExperimentalForeignApi::class)
private fun pathUpdates() = callbackFlow {
    val monitor = nw_path_monitor_create()
    nw_path_monitor_set_queue(monitor, dispatch_queue_create("vigil.network-path", null))
    // iOS names the path it's on as soon as this starts: the addresses then are the ones already seen.
    nw_path_monitor_set_update_handler(monitor) { trySend(Unit) }
    nw_path_monitor_start(monitor)
    awaitClose { nw_path_monitor_cancel(monitor) }
}.conflate()
