package io.github.tiper.vigil.ui.about

import androidx.compose.runtime.Composable

/** The version people see, or `null` where nothing packages one. */
@Composable
expect fun appVersion(): String?
