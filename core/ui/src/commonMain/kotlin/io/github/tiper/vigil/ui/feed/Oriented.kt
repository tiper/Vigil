package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import io.github.tiper.vigil.domain.model.PictureOrientation

/**
 * Turns content drawn by Compose the way [orientation] says. Sideways content is laid out with
 * width and height swapped, so once rotated it fills the same space.
 */
internal fun Modifier.oriented(orientation: PictureOrientation): Modifier {
    if (orientation == PictureOrientation()) return this
    return this
        .graphicsLayer { if (orientation.mirrored) scaleX = -1f }
        .layout { measurable, constraints ->
            if (!orientation.isSideways) {
                val placeable = measurable.measure(constraints)
                return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            val placeable = measurable.measure(
                Constraints(constraints.minHeight, constraints.maxHeight, constraints.minWidth, constraints.maxWidth),
            )
            layout(placeable.height, placeable.width) {
                placeable.place((placeable.height - placeable.width) / 2, (placeable.width - placeable.height) / 2)
            }
        }
        .graphicsLayer { rotationZ = orientation.rotation.degrees.toFloat() }
}
