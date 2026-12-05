package io.github.tiper.vigil.navigation

import androidx.compose.runtime.Composable

/**
 * Feeds back keys that Compose doesn't already treat as "back" (the webOS remote's Back button)
 * into the navigation-event dispatcher, so they behave exactly like system back or Escape.
 * On the first screen they hand back to the platform instead, which leaves the app.
 */
@Composable
internal expect fun PlatformBackKeys(isAtRoot: Boolean)
