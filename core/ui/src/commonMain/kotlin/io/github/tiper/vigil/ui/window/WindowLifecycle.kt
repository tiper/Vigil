package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle

/**
 * The app's own lifecycle, for what depends on whether it's on screen at all: a screen's lifecycle
 * also drops as soon as it's left, while it's still fading out.
 */
val LocalWindowLifecycle = staticCompositionLocalOf<Lifecycle?> { null }
