package io.github.tiper.vigil.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.stream_stats_reveal
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.ui.theme.VigilColors
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.stringResource

/**
 * One line such as "H.264 · 1920×1080 · 25 fps · 512 KB/s", which pushes out as a connection starts and
 * retracts when it ends. The codec and size don't change while it's up, so they retract after [DETAILS_FOR].
 * Collects [source] itself, so that its figures changing each second redraw only this.
 *
 * @param revealOnTap whether touching the line brings the codec and size back for [DETAILS_FOR].
 * Only where nothing underneath wants the touch: on a tile it would open the camera instead.
 */
@Composable
fun StreamStatsLabel(source: Flow<StreamStats?>, modifier: Modifier = Modifier, revealOnTap: Boolean = false) {
    val stats = source.collectAsStateWithLifecycle(null).value
    // There's nothing left to show on the way out, so that shows what there last was.
    var last by remember { mutableStateOf(stats) }
    if (stats != null) last = stats
    var details by remember { mutableStateOf(true) }
    // Counted rather than set, so that asking again while they're up starts the wait over.
    var asked by remember { mutableStateOf(0) }
    val stream = stats?.let { listOf(it.codec, it.width, it.height) }
    LaunchedEffect(stream, asked) {
        if (stream != null) {
            details = true
            delay(DETAILS_FOR)
            details = false
        }
    }
    val reveal = stringResource(Res.string.stream_stats_reveal)
    AnimatedVisibility(stats != null, modifier, enter = pushOut, exit = retract) {
        last?.let {
            Row(
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(VigilColors.Scrim)
                    .then(if (revealOnTap) Modifier.clickable(onClickLabel = reveal) { asked++ } else Modifier)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                // Weighted so that where there's no room, as on a small tile, these give way to the rates.
                AnimatedVisibility(details, Modifier.weight(1f, fill = false), enter = pushOut, exit = retract) { StatsText(it.details()) }
                StatsText(it.rates())
            }
        }
    }
}

@Composable
private fun StatsText(text: String) {
    Text(text = text, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
}

private val pushOut = expandHorizontally(tween(300), Alignment.End) + fadeIn(tween(300))
private val retract = shrinkHorizontally(tween(300), Alignment.End) + fadeOut(tween(300))

private val DETAILS_FOR = 5.seconds

/** All of it on one line, as the label opened shows it. */
fun StreamStats.summary(): String = details() + rates()

private fun StreamStats.details(): String = listOfNotNull(
    codec,
    if (width != null && height != null) "$width×$height" else null,
).joinToString(separator = " · ", postfix = " · ")

private fun StreamStats.rates(): String = "${oneDecimalBelowTen(framesPerSecond)} fps · ${dataRate(bytesPerSecond)}"

private fun dataRate(bytesPerSecond: Long): String {
    val kilobytes = bytesPerSecond / 1024.0
    return if (kilobytes < 1024) "${kilobytes.roundToLong()} KB/s" else "${oneDecimalBelowTen(kilobytes / 1024)} MB/s"
}

/** "0.2", "7.5", "25": decimals only where they matter. */
private fun oneDecimalBelowTen(value: Double): String {
    if (value >= 10) return value.roundToLong().toString()
    val tenths = (value * 10).roundToInt()
    return if (tenths % 10 == 0) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
}
