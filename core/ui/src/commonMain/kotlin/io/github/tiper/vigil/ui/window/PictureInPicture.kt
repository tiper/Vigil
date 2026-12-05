package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** A small window with just the camera's picture, floating over other apps. */
@Stable
interface PictureInPicture {
    /** Whether the picture is in that window now, to hide the controls. */
    val isActive: Boolean

    /** Whether [enter] works here; where it doesn't, leaving the app may still start it. */
    val canEnter: Boolean

    /** Whether Vigil itself must offer the way back, as the platform's window has none. */
    val canExit: Boolean get() = false

    fun enter()

    fun exit() = Unit
}

/** The picture-in-picture of the screen around, for a camera's picture to join on platforms that need it. */
val LocalPictureInPicture = staticCompositionLocalOf<PictureInPicture?> { null }

/** Whether anyone can see what's under this lifecycle. */
fun Lifecycle.seen(pictureInPicture: PictureInPicture?): Flow<Boolean> {
    // In picture-in-picture the app is in the background, but its picture is still showing.
    val small = snapshotFlow { pictureInPicture?.isActive == true }
    return currentStateFlow
        .combine(small) { state, small -> state.isAtLeast(if (small) Lifecycle.State.CREATED else Lifecycle.State.STARTED) }
        .distinctUntilChanged()
}

/**
 * While [available], [PictureInPicture.enter] shrinks the app into a small window that floats over
 * others, where the platform has one. Only that does: leaving the app just leaves it.
 *
 * @param portrait whether the picture is taller than it is wide (a camera turned sideways).
 */
@Composable
expect fun rememberPictureInPicture(available: Boolean, portrait: Boolean = false): PictureInPicture

/** For platforms without one. */
internal object NoPictureInPicture : PictureInPicture {
    override val isActive = false
    override val canEnter = false

    override fun enter() = Unit
}
