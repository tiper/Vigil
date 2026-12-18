package io.github.tiper.vigil

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.navigation.Route

/**
 * How a motion alert shows over the screen on top.
 *
 * @param watching the cameras on screen, with nothing to point out there.
 * @param low whether it comes up from the bottom, which on most screens has the least under it to press.
 * @param overTabs whether the tabs are along that bottom.
 * @param busy whether the user is at something it would get in the way of.
 * @param inTheLog whether the event log is on screen, where a new event is already in sight.
 */
internal data class AlertPlacement(
    val watching: Set<CameraId>,
    val low: Boolean,
    val overTabs: Boolean,
    val busy: Boolean,
    val inTheLog: Boolean,
)

/**
 * @param onTheWall the cameras on the wall's page, which outlines the one an alert is about.
 * @param viewerHasRoom whether the viewer has its controls below the picture, rather than along the bottom of it.
 * @param eventOpen whether an event has the screen to itself, in place of the log and the tabs.
 */
internal fun alertPlacement(top: Route?, tab: HomeTab, onTheWall: Set<CameraId>, viewerHasRoom: Boolean, eventOpen: Boolean = false) = AlertPlacement(
    watching = when (top) {
        is Route.CameraViewer -> setOf(top.cameraId)
        Route.CameraWall -> onTheWall
        else -> emptySet()
    },
    low = when {
        // An open event has its play and Watch live buttons along the bottom.
        eventOpen -> false
        top is Route.CameraViewer -> viewerHasRoom
        // These have their controls along the bottom.
        top is Route.Recordings || top == Route.CameraWall -> false
        else -> true
    },
    overTabs = top == Route.CameraList && !eventOpen,
    // Somebody filling in a form is busy with it, and the banner would take the place of what comes next.
    busy = top is Route.CameraEditor,
    inTheLog = !eventOpen && (top is Route.MotionEvents || (top == Route.CameraList && tab == HomeTab.Events)),
)

/**
 * The logs with an event open, once [log] says whether it has. Each log is kept on its own, so one on
 * its way out, or one opened over it, can't change what another said. By instance, since two logs can
 * be equal.
 */
internal fun List<Route>.withEventOpen(log: Route, open: Boolean): List<Route> {
    val others = filter { it !== log }
    return if (open) others + log else others
}

internal fun List<Route>.hasEventOpen(log: Route?): Boolean = any { it === log }

/** Holds [withEventOpen]'s answer, telling equal logs apart as it does. */
internal fun logsWithEventOpenState(): MutableState<List<Route>> = mutableStateOf(emptyList(), referentialEqualityPolicy())
