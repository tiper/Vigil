package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.ImageBitmap

/** A grid of small pictures would otherwise decode every frame of every camera in full. */
internal actual fun decodeJpeg(jpeg: ByteArray, longestSide: Int, ring: FrameRing<ImageBitmap>?): ImageBitmap = decodeSkia(jpeg, longestSide)
