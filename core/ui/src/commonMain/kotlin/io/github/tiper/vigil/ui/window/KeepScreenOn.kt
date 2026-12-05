package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable

/**
 * Keeps the display on while in composition, for screens people watch without touching. Navigating
 * between two such screens shows the new one before the old one leaves, so each platform counts.
 */
@Composable
expect fun KeepScreenOn()
