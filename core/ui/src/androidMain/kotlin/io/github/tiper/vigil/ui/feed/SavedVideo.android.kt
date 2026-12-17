package io.github.tiper.vigil.ui.feed

import android.net.Uri
import android.text.format.DateUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.core.ui.resources.video_open_elsewhere
import io.github.tiper.vigil.core.ui.resources.video_position
import io.github.tiper.vigil.core.ui.resources.video_unplayable
import io.github.tiper.vigil.core.ui.resources.video_unplayable_body
import io.github.tiper.vigil.core.ui.resources.video_unplayable_open
import io.github.tiper.vigil.ui.chrome.ChromeFade
import io.github.tiper.vigil.ui.chrome.chromeActivity
import io.github.tiper.vigil.ui.chrome.rememberChromeState
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.PlayButton
import io.github.tiper.vigil.ui.components.shadeFromBottom
import io.github.tiper.vigil.ui.components.shadeFromTop
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.LastInputHost
import io.github.tiper.vigil.ui.input.lastInput
import io.github.tiper.vigil.ui.input.movesFocus
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.theme.VigilTheme
import io.github.tiper.vigil.ui.window.KeepScreenOn
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * Plays the [video] a recording was saved as, in the whole window, or says that this phone can't:
 * not every one plays every camera's video by itself.
 *
 * @param onOpenElsewhere shows it in another app, where it can be.
 */
@Composable
fun SavedVideo(video: Uri, onBack: () -> Unit, onOpenElsewhere: (() -> Unit)?) {
    var failed by remember { mutableStateOf(false) }
    VigilTheme(darkTheme = true) {
        // On its own, outside the app that keeps track of it.
        LastInputHost {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    if (failed) Unplayable(onBack, onOpenElsewhere) else Player(video, onBack, onFail = { failed = true })
                }
            }
        }
    }
}

@Composable
private fun Player(video: Uri, onBack: () -> Unit, onFail: () -> Unit) {
    val context = LocalContext.current
    // Keys are for the controls here, and it would take them for itself.
    val player = remember { VideoView(context).apply { isFocusable = false } }
    val chrome = rememberChromeState()
    var length by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val toggle = {
        // At its end, it starts over by itself.
        if (player.isPlaying) player.pause() else player.start()
        playing = player.isPlaying
        chrome.show()
    }
    // Paused or over, there's nothing to see but the picture it stopped at, and nothing to say how to go on.
    SideEffect { chrome.pinned = !playing || dragging }
    if (playing) {
        KeepScreenOn()
        LaunchedEffect(Unit) {
            while (true) {
                if (!dragging) position = player.currentPosition
                delay(POSITION_EVERY)
            }
        }
    }
    val focus = remember { FocusRequester() }
    val keys = lastInput == LastInput.Keys
    val picture = remember { FocusRequester() }
    // With the controls gone, the picture has to hear the key that brings them back.
    LaunchedEffect(chrome.visible, keys) { if (keys) runCatching { (if (chrome.visible) focus else picture).requestFocus() } }
    Box(
        Modifier
            .fillMaxSize()
            .chromeActivity(chrome)
            .onPreviewKeyEvent {
                val down = it.type == KeyEventType.KeyDown
                when {
                    it.key == Key.MediaPlayPause -> true.also { _ -> if (down) toggle() }
                    // Only those that look for a control: the volume goes on doing its job.
                    down && !chrome.visible && (it.key.movesFocus || it.key == Key.Enter || it.key == Key.Spacebar) -> true.also { chrome.show() }
                    else -> false
                }
            }
            .focusRequester(picture)
            .focusable()
            .pointerInput(Unit) { detectTapGestures { chrome.toggle() } },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                player.setOnPreparedListener {
                    length = player.duration.coerceAtLeast(0)
                    player.start()
                    playing = true
                }
                player.setOnCompletionListener {
                    playing = false
                    position = length
                    // What to do next is among the controls.
                    chrome.show()
                }
                player.setOnErrorListener { _, _, _ ->
                    onFail()
                    true
                }
                player.setVideoURI(video)
                // Given both, it keeps the shape of the picture within them; given one, it stretches the other.
                FrameLayout(it).apply { addView(player, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)) }
            },
        )
        ChromeFade(chrome.visible, Modifier.align(Alignment.TopStart)) {
            Box(Modifier.fillMaxWidth().shadeFromTop(alpha = 0.7f).safeDrawingPadding().padding(bottom = 16.dp)) {
                IconButton(onClick = onBack) { Icon(VigilIcons.Back, stringResource(Res.string.back)) }
            }
        }
        ChromeFade(chrome.visible, Modifier.align(Alignment.BottomCenter)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .shadeFromBottom(alpha = 0.7f)
                    .safeDrawingPadding()
                    .padding(start = 16.dp, top = 24.dp, end = 16.dp, bottom = 8.dp),
            ) {
                PlayButton(playing, onClick = toggle, Modifier.focusRequester(focus))
                val at = clock(position)
                val label = stringResource(Res.string.video_position)
                Text(at, style = TIME)
                Slider(
                    value = position.toFloat(),
                    onValueChange = {
                        dragging = true
                        position = it.roundToInt()
                        player.seekTo(position)
                    },
                    onValueChangeFinished = { dragging = false },
                    valueRange = 0f..length.coerceAtLeast(1).toFloat(),
                    colors = SliderDefaults.colors(thumbColor = VigilColors.Amber, activeTrackColor = VigilColors.Amber, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
                    modifier = Modifier.weight(1f).semantics {
                        contentDescription = label
                        // Not every second of it, which a screen reader would say one after another.
                        stateDescription = if (playing && !dragging) clock(position / SPOKEN_STEP * SPOKEN_STEP) else at
                    },
                )
                Text(clock(length), style = TIME)
            }
        }
    }
}

/** As "1:05", with hours only where there are any. */
private fun clock(ms: Int): String = DateUtils.formatElapsedTime(ms / 1000L)

/** Digits all as wide as each other, so that nothing beside them moves as they change. */
private val TIME = TextStyle(fontSize = 14.sp, fontFeatureSettings = "tnum")

private const val SPOKEN_STEP = 10_000

private val POSITION_EVERY = 200.milliseconds

@Composable
private fun Unplayable(onBack: () -> Unit, onOpenElsewhere: (() -> Unit)?) {
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        EmptyState(
            VigilIcons.Videocam,
            stringResource(Res.string.video_unplayable),
            stringResource(if (onOpenElsewhere != null) Res.string.video_unplayable_open else Res.string.video_unplayable_body),
        ) {
            if (onOpenElsewhere != null) MainButton(onClick = onOpenElsewhere) { Text(stringResource(Res.string.video_open_elsewhere)) }
        }
        IconButton(onClick = onBack) { Icon(VigilIcons.Back, stringResource(Res.string.back)) }
    }
}
