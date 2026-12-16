package io.github.tiper.vigil.feature.cameras.list

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkReachTest {
    private val reach = NetworkReach()
    private val away = CameraFeed.Failed(FeedFailure.Unreachable, network = "192.168.1.x")
    private val picture = CameraFeed.Frame(byteArrayOf())

    private suspend fun outOfReach() = reach.outOfReach.first()

    /** A tile showing the camera at [host], fed by what's sent to the channel until that's closed. */
    private fun TestScope.tile(host: String): Channel<CameraFeed> {
        val items = Channel<CameraFeed>(Channel.UNLIMITED)
        val camera = Camera(CameraId(host), host, StreamSource.Rtsp("rtsp://$host/live"))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reach.watch(camera, items.consumeAsFlow()).collect {} }
        return items
    }

    @Test
    fun saysOnceWhichNetworkSeveralCamerasAreOn() = runTest {
        tile("192.168.1.10").send(away)
        tile("192.168.1.11").send(away)
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun tryingAgainDoesNotTakeItBack() = runTest {
        val tile = tile("192.168.1.10")
        tile.send(away)
        tile.send(CameraFeed.Connecting)
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun aCameraPlayingThroughAVpnMeansItsNetworkIsWithinReach() = runTest {
        tile("192.168.1.10").send(away)
        tile("192.168.1.11").send(picture)
        assertEquals(emptyList(), outOfReach())
    }

    @Test
    fun soDoesACameraWithNoRoomForAnotherViewer() = runTest {
        tile("192.168.1.10").send(away)
        tile("192.168.1.11").send(CameraFeed.Failed(FeedFailure.Busy))
        assertEquals(emptyList(), outOfReach())
    }

    @Test
    fun aRefusedSignInMayBeFromBeforeTheDeviceLeft() = runTest {
        tile("192.168.1.10").send(away)
        tile("192.168.1.11").send(CameraFeed.Failed(FeedFailure.WrongPassword))
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun aRefusedConnectionMayBeARoutersDoing() = runTest {
        tile("192.168.1.10").send(CameraFeed.Failed(FeedFailure.Refused, network = "192.168.1.x"))
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun leavingHomeWithACameraPlayingIsNoticed() = runTest {
        val tile = tile("192.168.1.10")
        tile.send(picture)
        tile.send(CameraFeed.Failed(FeedFailure.Dropped))
        tile.send(CameraFeed.Connecting)
        tile.send(away)
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun aTileTakingOverACameraKeepsItsWordWhenTheOldOneGoes() = runTest {
        val old = tile("192.168.1.10")
        old.send(away)
        tile("192.168.1.10").send(away)
        old.close()
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun aCameraPlayingOnAnotherNetworkSaysNothingOfThisOne() = runTest {
        tile("192.168.1.10").send(away)
        tile("203.0.113.9").send(picture)
        tile("10.20.30.5").send(picture)
        assertEquals(listOf("192.168.1.x"), outOfReach())
    }

    @Test
    fun comingHomeClearsItEvenForACameraThatIsOff() = runTest {
        val tile = tile("192.168.1.10")
        tile.send(away)
        tile.send(CameraFeed.Failed(FeedFailure.Unreachable))
        assertEquals(emptyList(), outOfReach())
    }

    @Test
    fun aCameraNoLongerOnScreenIsForgotten() = runTest {
        val tile = tile("192.168.1.10")
        tile.send(away)
        tile.close()
        assertEquals(emptyList(), outOfReach())
    }
}
