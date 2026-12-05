package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable

/** Browsers can't reach cameras' speakers: RTSP has no sockets, and web interfaces no CORS. */
@Composable
actual fun rememberMicrophone(): Microphone? = null
