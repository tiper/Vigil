package io.github.tiper.vigil.android.devicecamera

import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class NewcomersTest {

    @Test
    fun theOldestMakesWayWhenThereIsNoRoom() = runBlocking {
        val newcomers = Newcomers(this, patience = 1.minutes)
        val sockets = List(MAX_NEWCOMERS + 2) { Socket() }
        sockets.forEach(newcomers::add)
        assertEquals(sockets.take(2), sockets.filter(Socket::isClosed))
        // Too late to be welcome.
        assertEquals(sockets.drop(2), sockets.filter(newcomers::remove))
        coroutineContext.job.cancelChildren()
    }

    @Test
    fun whoeverIsWelcomeStaysAndLeavesItsRoomToAnother() = runBlocking {
        val newcomers = Newcomers(this, patience = 1.minutes)
        val welcome = Socket().also(newcomers::add)
        newcomers.remove(welcome)
        val others = List(MAX_NEWCOMERS) { Socket() }
        others.forEach(newcomers::add)
        assertFalse((others + welcome).any(Socket::isClosed))
        coroutineContext.job.cancelChildren()
    }

    @Test
    fun timeRunsOutOnlyForThoseStillWaitedOn() = runBlocking {
        val late = Socket()
        val welcome = Socket()
        // Returns once each one's time is up or no longer counted.
        coroutineScope {
            val newcomers = Newcomers(this, patience = 50.milliseconds)
            newcomers.add(late)
            newcomers.add(welcome)
            newcomers.remove(welcome)
        }
        assertEquals(listOf(true, false), listOf(late.isClosed, welcome.isClosed))
    }

    @Test
    fun theyGoWhenTheServiceStops() = runBlocking {
        val waiting = Socket()
        val welcome = Socket()
        launch {
            val newcomers = Newcomers(this, patience = 1.minutes)
            newcomers.add(waiting)
            newcomers.add(welcome)
            newcomers.remove(welcome)
        }.apply {
            yield()
            cancelAndJoin()
        }
        assertEquals(listOf(true, false), listOf(waiting.isClosed, welcome.isClosed))
    }
}
