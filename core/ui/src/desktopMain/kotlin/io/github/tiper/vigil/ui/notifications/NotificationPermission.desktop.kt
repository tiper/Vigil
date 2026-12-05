package io.github.tiper.vigil.ui.notifications

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
actual fun rememberNotificationAccess(): NotificationAccess =
    remember { NotificationAccess(isAllowed = { true }, request = {}, openSettings = {}) }

actual val canWatchInBackground: Boolean = false
