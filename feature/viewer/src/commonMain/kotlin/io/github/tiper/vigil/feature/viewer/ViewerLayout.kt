package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlin.math.ceil

/**
 * The viewer's parts. [upright], the picture is as wide as the screen, with [bar] above it and
 * [panel] below. Otherwise it fills the screen, with [bar] over it, and there's no panel.
 *
 * The picture is one part whichever way, so that turning the phone or putting the controls away
 * moves it and never starts it again.
 *
 * @param aspect the picture's width over its height.
 */
@Composable
internal fun ViewerLayout(
    upright: Boolean,
    aspect: Float,
    picture: @Composable () -> Unit,
    bar: @Composable () -> Unit,
    panel: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settled by animateFloatAsState(if (upright) 1f else 0f, tween(SETTLE_MILLIS))
    Layout(contents = listOf(picture, bar, panel), modifier = modifier) { (pictures, bars, panels), constraints ->
        val screen = IntSize(constraints.maxWidth, constraints.maxHeight)
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placedBars = bars.map { it.measure(loose) }
        val barHeight = placedBars.maxOfOrNull { it.height } ?: 0
        val framed = uprightPicture(screen, aspect)
        val placedPictures = pictures.map { it.measure(Constraints.fixed(screen.width, lerp(screen.height, framed.height, settled))) }
        val panelTop = barHeight + framed.height
        val panelWidth = minOf(screen.width, PANEL_WIDTH.roundToPx())
        val placedPanels = panels.map { it.measure(Constraints.fixed(panelWidth, (screen.height - panelTop).coerceAtLeast(0))) }
        layout(screen.width, screen.height) {
            placedPictures.forEach { it.place(0, lerp(0, barHeight, settled)) }
            placedPanels.forEach { it.place((screen.width - panelWidth) / 2, panelTop) }
            placedBars.forEach { it.place(0, 0) }
        }
    }
}

/** How big a picture of [aspect] is on an upright [screen]: as wide, unless that leaves too little below it. */
internal fun uprightPicture(screen: IntSize, aspect: Float): IntSize =
    // Up, not to the nearest: a pixel short and the picture shrinks to fit, leaving a black line beside it.
    IntSize(screen.width, ceil(minOf(screen.width / aspect, screen.height * TALLEST_PICTURE) - ROUNDING).toInt())

/** What dividing can be out by, which isn't another pixel. */
private const val ROUNDING = 0.01f
private const val TALLEST_PICTURE = 0.6f
private const val SETTLE_MILLIS = 250

/** Lines much longer than this are hard to follow, on a tablet. */
private val PANEL_WIDTH = 632.dp

/** How wide a picture [aspect] wide is once turned by [orientation]: a quarter turn swaps its sides. */
internal fun shownAspect(aspect: Float, orientation: PictureOrientation?): Float =
    if (orientation?.isSideways == true) 1f / aspect else aspect
