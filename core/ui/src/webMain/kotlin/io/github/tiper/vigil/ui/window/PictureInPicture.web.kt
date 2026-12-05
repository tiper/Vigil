package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable

@Composable
actual fun rememberPictureInPicture(available: Boolean, portrait: Boolean): PictureInPicture = NoPictureInPicture
