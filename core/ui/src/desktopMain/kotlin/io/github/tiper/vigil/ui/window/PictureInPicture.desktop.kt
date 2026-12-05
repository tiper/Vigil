package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.Window

@Composable
actual fun rememberPictureInPicture(available: Boolean, portrait: Boolean): PictureInPicture {
    val pictureInPicture = remember { WindowPictureInPicture() }
    pictureInPicture.available = available
    pictureInPicture.portrait = portrait
    // Leaving the camera puts the window back.
    DisposableEffect(pictureInPicture) { onDispose(pictureInPicture::exit) }
    return pictureInPicture
}

/** Shrinks Vigil's own window into a corner of the screen, above other windows. */
private class WindowPictureInPicture : PictureInPicture {
    override var isActive by mutableStateOf(false)
    var available by mutableStateOf(false)
    var portrait = false
    private var window: Window? = null
    private var bounds: Rectangle? = null

    override val canEnter: Boolean get() = available
    override val canExit = true

    override fun enter() {
        if (isActive || !available) return
        val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow ?: return
        this.window = window
        bounds = window.bounds
        val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val (width, height) = if (portrait) 270 to 480 else 480 to 300
        window.isAlwaysOnTop = true
        window.bounds = Rectangle(screen.x + screen.width - width - MARGIN, screen.y + screen.height - height - MARGIN, width, height)
        isActive = true
    }

    override fun exit() {
        if (!isActive) return
        window?.apply {
            isAlwaysOnTop = false
            bounds?.let(::setBounds)
            toFront()
        }
        window = null
        isActive = false
    }

    private companion object {
        const val MARGIN = 24
    }
}
