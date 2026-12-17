package io.github.tiper.vigil.ui.components

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Darkens a picture from the top down, for what's written over it. */
fun Modifier.shadeFromTop(alpha: Float = 0.75f): Modifier = background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = alpha), Color.Transparent)))

/** The same from the bottom up. */
fun Modifier.shadeFromBottom(alpha: Float = 0.75f): Modifier = background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = alpha))))
