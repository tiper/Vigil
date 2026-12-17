package io.github.tiper.vigil.ui.window

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.unit.IntOffset

/** How much of the bottom of a screen an alert's banner is taking, in pixels; nothing while there isn't one. */
val LocalBannerRoom = staticCompositionLocalOf<State<Int>> { mutableIntStateOf(0) }

/** Puts a message along the bottom above an alert's banner, which would otherwise cover it and what it offers. */
fun Modifier.clearOfBanner(): Modifier = composed {
    val room = LocalBannerRoom.current
    offset { IntOffset(0, -room.value) }
}
