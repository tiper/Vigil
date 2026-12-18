package io.github.tiper.vigil

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.navigation.Route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertPlacementTest {
    private val door = CameraId("door")
    private val garden = CameraId("garden")

    private fun over(top: Route?, tab: HomeTab = HomeTab.Cameras, viewerHasRoom: Boolean = false, eventOpen: Boolean = false) =
        alertPlacement(top, tab, onTheWall = setOf(garden), viewerHasRoom, eventOpen)

    @Test
    fun saysNothingOfCamerasOnScreen() {
        assertEquals(setOf(door), over(Route.CameraViewer(door)).watching)
        assertEquals(setOf(garden), over(Route.CameraWall).watching)
        assertEquals(emptySet(), over(Route.CameraList).watching)
    }

    @Test
    fun staysOffControlsAlongTheBottom() {
        assertTrue(over(Route.CameraList).low)
        assertTrue(over(Route.CameraViewer(door), viewerHasRoom = true).low)
        assertFalse(over(Route.CameraViewer(door)).low)
        assertFalse(over(Route.Recordings(door)).low)
        assertFalse(over(Route.CameraWall).low)
    }

    @Test
    fun aNewEventIsAlreadyInTheLog() {
        assertTrue(over(Route.CameraList, HomeTab.Events).inTheLog)
        assertTrue(over(Route.MotionEvents()).inTheLog)
        assertFalse(over(Route.CameraList).inTheLog)
        assertFalse(over(Route.CameraViewer(door), HomeTab.Events).inTheLog)
    }

    @Test
    fun anOpenEventHidesTheLogAndTheTabs() {
        assertFalse(over(Route.CameraList, HomeTab.Events, eventOpen = true).inTheLog)
        assertFalse(over(Route.MotionEvents(), eventOpen = true).inTheLog)
        assertFalse(over(Route.CameraList, HomeTab.Events, eventOpen = true).overTabs)
        assertTrue(over(Route.CameraList, HomeTab.Events).overTabs)
        assertFalse(over(Route.CameraList, HomeTab.Events, eventOpen = true).low)
        assertFalse(over(Route.MotionEvents(), eventOpen = true).low)
        assertTrue(over(Route.MotionEvents()).low)
    }

    @Test
    fun aLogLeavingDoesNotCloseTheEventOfTheOneAfterIt() {
        val leaving = Route.MotionEvents()
        val coming = Route.MotionEvents()
        val open = emptyList<Route>().withEventOpen(coming, true).withEventOpen(leaving, false)
        assertTrue(open.hasEventOpen(coming))
        assertFalse(open.withEventOpen(coming, false).hasEventOpen(coming))
    }

    @Test
    fun closingOneLogsEventLeavesTheOneUnderIt() {
        val under = Route.MotionEvents()
        val over = Route.MotionEvents()
        val open = emptyList<Route>().withEventOpen(under, true).withEventOpen(over, true).withEventOpen(over, false)
        assertTrue(open.hasEventOpen(under))
        assertFalse(open.hasEventOpen(over))
    }

    @Test
    fun equalLogsAreToldApartOnScreen() {
        val first = Route.MotionEvents()
        val second = Route.MotionEvents()
        var open by logsWithEventOpenState()
        open = open.withEventOpen(first, true)
        open = open.withEventOpen(second, true)
        open = open.withEventOpen(first, false)
        assertTrue(open.hasEventOpen(second))
        assertFalse(open.hasEventOpen(first))
    }

    @Test
    fun waitsForAFormBeingFilledIn() {
        assertTrue(over(Route.CameraEditor(door)).busy)
        assertFalse(over(Route.CameraList).busy)
    }
}
