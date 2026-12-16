package io.github.tiper.vigil.feature.cameras.list

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.privateNetwork
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Which of the cameras' networks this device isn't on and can't get a picture from, going by how the
 * feeds on screen fare: said once for all of them, with what to do, where a tile only has room for what's wrong.
 */
internal class NetworkReach {
    /** By the tile showing it, not by camera: a tile that takes over a camera mustn't lose its word when the old one goes. */
    private val tiles = MutableStateFlow<Map<Any, Reach>>(emptyMap())

    /**
     * The networks out of reach. One where any camera plays, or fails as in [ANSWERS], isn't: there's
     * a way there, such as a VPN, and what's wrong with the others is their own.
     */
    val outOfReach: Flow<List<String>> = tiles.map { tiles ->
        tiles.values.groupBy { it.network }.filterValues { cameras -> cameras.none { it.answers } }.keys.sorted()
    }

    /** [feed] as it is, noting how [camera] fares for as long as it's collected. */
    fun watch(camera: Camera, feed: Flow<CameraFeed>): Flow<CameraFeed> {
        val network = privateNetwork(camera.source.url) ?: return feed
        return flow {
            val tile = Any()
            var last: Boolean? = null
            try {
                feed.collect { item ->
                    val answers = item.answers(last)
                    // Once per change, not per frame.
                    if (answers != last) {
                        last = answers
                        tiles.update { if (answers == null) it - tile else it + (tile to Reach(network, answers)) }
                    }
                    emit(item)
                }
            } finally {
                tiles.update { it - tile }
            }
        }
    }

    /** Whether there's a way to the camera: [last] while this says nothing new, `null` for a failure that doesn't tell. */
    private fun CameraFeed.answers(last: Boolean?): Boolean? = when (this) {
        is CameraFeed.Frame, is CameraFeed.Video -> true
        is CameraFeed.Failed -> when {
            failure in ANSWERS -> true
            network != null -> false
            else -> null
        }
        CameraFeed.Connecting, CameraFeed.Stalled, is CameraFeed.PlatformPlayback -> last
    }

    private class Reach(val network: String, val answers: Boolean)

    private companion object {
        /**
         * What most likely came from the camera itself. Not [FeedFailure.Refused], which a router on the
         * way often says for it, nor a refused sign-in, which is repeated for minutes without asking again.
         */
        val ANSWERS = setOf(
            FeedFailure.Busy,
            FeedFailure.NotFound,
            FeedFailure.Untrusted,
            FeedFailure.NewCertificate,
            FeedFailure.ChangedCertificate,
        )
    }
}
