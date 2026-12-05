package io.github.tiper.vigil.ui.lock

import androidx.compose.runtime.Composable

@Composable
actual fun rememberDeviceUnlock(reason: String): ((onResult: (Boolean) -> Unit) -> Unit)? = null
