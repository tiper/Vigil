package io.github.tiper.vigil.ui.time

import androidx.compose.runtime.Composable

@Composable
actual fun TimeChooser(minute: Int, is24Hour: Boolean, onChange: (Int) -> Unit) = ClockTimeChooser(minute, is24Hour, onChange)
