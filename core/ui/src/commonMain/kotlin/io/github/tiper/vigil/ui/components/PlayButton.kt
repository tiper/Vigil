package io.github.tiper.vigil.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.video_pause
import io.github.tiper.vigil.core.ui.resources.video_play
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import org.jetbrains.compose.resources.stringResource

/** Plays a video, or pauses it while it's [playing]. */
@Composable
fun PlayButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(
        onClick = onClick,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = VigilColors.Amber, contentColor = VigilColors.OnAmber),
        modifier = modifier.size(56.dp),
    ) {
        if (playing) Icon(VigilIcons.Pause, stringResource(Res.string.video_pause)) else Icon(Icons.Default.PlayArrow, stringResource(Res.string.video_play))
    }
}
