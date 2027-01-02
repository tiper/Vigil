package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.domain.model.CameraFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * Lets a slow collector of H.264 frames fall behind without holding up the shared feed. Up to
 * [capacity] items queue up; past that the queue is dropped, and since frames build on each
 * other the collector waits for the next keyframe.
 */
internal fun Flow<CameraFeed>.withVideoBacklog(capacity: Int): Flow<CameraFeed> = flow {
    coroutineScope {
        val queue = Channel<CameraFeed>(capacity)
        launch {
            var waitingForKeyframe = false
            try {
                collect { item ->
                    if (item is CameraFeed.Video) {
                        if (waitingForKeyframe && !item.frame.isKeyframe) return@collect
                        waitingForKeyframe = false
                    }
                    if (queue.trySend(item).isSuccess) return@collect
                    do {
                        val dropped = queue.tryReceive()
                    } while (dropped.isSuccess)
                    if (item is CameraFeed.Video && !item.frame.isKeyframe) waitingForKeyframe = true else queue.trySend(item)
                }
            } finally {
                queue.close()
            }
        }
        for (item in queue) emit(item)
    }
}

/**
 * Shares this feed: it starts with the first collector and stops 15 seconds after the last, so
 * moving between screens or glancing at another app doesn't reconnect and wait for a keyframe. The replay starts over at each keyframe, so a new
 * collector can show the picture at once and nothing older is kept. Without a picture to go on
 * from, the replay is just the latest status; a picture that has stalled stays, followed by that.
 * Each time it stops it asks [release]: once that says yes, its sharing stops for good, and
 * nothing may subscribe to it after that.
 */
internal fun Flow<CameraFeed>.shareSinceKeyframe(scope: CoroutineScope, replay: Int, release: () -> Boolean = { false }): SharedFlow<CameraFeed> {
    val shared = MutableSharedFlow<CameraFeed>(replay)
    scope.launch {
        SHARING.command(shared.subscriptionCount).collectLatest { command ->
            if (command != SharingCommand.START) {
                shared.resetReplayCache()
                if (release()) this@launch.cancel()
                return@collectLatest
            }
            collect { item ->
                val startsOver = when (item) {
                    is CameraFeed.Video -> item.frame.isKeyframe
                    // The picture it's about stays.
                    CameraFeed.Stalled -> false
                    else -> shared.replayCache.none { it is CameraFeed.Video }
                }
                if (startsOver) shared.resetReplayCache()
                shared.emit(item)
            }
        }
    }
    return shared
}

private val SHARING = SharingStarted.WhileSubscribed(stopTimeoutMillis = 15_000, replayExpirationMillis = 0)
