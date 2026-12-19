package io.github.tiper.vigil.ui.window

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.IntOffset

/** How much of the bottom of a screen an alert's banner is taking, in pixels; nothing while there isn't one. */
val LocalBannerRoom = staticCompositionLocalOf<State<Int>> { mutableIntStateOf(0) }

/** Puts a message along the bottom above an alert's banner, which would otherwise cover it and what it offers. */
fun Modifier.clearOfBanner(): Modifier = composed {
    val room = LocalBannerRoom.current
    offset { IntOffset(0, -room.value) }
}

/** Like [clearOfBanner], but takes the room under it as well, so that what's laid out around it, such as a list's last rows, keeps clear of it too. */
fun Modifier.aboveBanner(): Modifier = composed {
    val room = LocalBannerRoom.current
    layout { measurable, constraints ->
        val under = room.value.coerceAtLeast(0)
        val placeable = measurable.measure(constraints.offset(vertical = -under))
        layout(placeable.width, placeable.height + under) { placeable.place(0, 0) }
    }
}
