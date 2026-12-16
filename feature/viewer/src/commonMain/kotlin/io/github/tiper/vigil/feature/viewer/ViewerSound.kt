package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.hold_to_talk
import io.github.tiper.vigil.feature.viewer.resources.sound_off
import io.github.tiper.vigil.feature.viewer.resources.sound_on
import io.github.tiper.vigil.feature.viewer.resources.stop_talking
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.chrome.HoldWhile
import io.github.tiper.vigil.ui.feed.AudioPlayer
import io.github.tiper.vigil.ui.feed.rememberMicrophone
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.window.LocalPictureInPicture
import io.github.tiper.vigil.ui.window.seen
import org.jetbrains.compose.resources.stringResource

/** Turns the camera's sound on and off; shown once the camera sends some. */
@Composable
internal fun SoundButton(viewModel: CameraViewerViewModel) {
    val hasAudio by viewModel.hasAudio.collectAsStateWithLifecycle()
    val soundOn by viewModel.soundOn.collectAsStateWithLifecycle()
    if (!hasAudio) return
    if (soundOn) {
        ChromeButton(VigilIcons.VolumeUp, stringResource(Res.string.sound_off), onClick = viewModel::toggleSound)
    } else {
        ChromeButton(VigilIcons.VolumeOff, stringResource(Res.string.sound_on), onClick = viewModel::toggleSound)
    }
}

/** Plays the camera's sound while it's on: apart from [SoundButton], so it outlasts the controls fading. */
@Composable
internal fun CameraSound(viewModel: CameraViewerViewModel) {
    val hasAudio by viewModel.hasAudio.collectAsStateWithLifecycle()
    val soundOn by viewModel.soundOn.collectAsStateWithLifecycle()
    val speaking by viewModel.talk.speaking.collectAsStateWithLifecycle()
    // Another screen or the background watcher can be keeping this camera's stream going.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pictureInPicture = LocalPictureInPicture.current
    val heard by remember(lifecycle, pictureInPicture) { lifecycle.seen(pictureInPicture) }.collectAsState(false)
    if (hasAudio && soundOn && !speaking && heard) AudioPlayer(viewModel.audio)
}

/**
 * Records while held, and plays that on the camera's speaker when let go; shown for cameras with
 * one. Screen readers and keyboards start and stop it with two presses instead.
 */
@Composable
internal fun TalkButton(talk: ViewerTalk, chrome: ChromeState) {
    val microphone = rememberMicrophone() ?: return
    val speaker by talk.speaker.collectAsStateWithLifecycle()
    val sending by talk.sending.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    var recording by remember { mutableStateOf(false) }
    if (speaker == null) return
    chrome.HoldWhile(recording)

    fun start() {
        if (recording || sending) return
        when {
            !microphone.isAllowed -> microphone.request()
            microphone.start() -> {
                recording = true
                talk.setSpeaking(true)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            else -> talk.microphoneFailed()
        }
    }

    fun stop(send: Boolean) {
        if (!recording) return
        recording = false
        talk.setSpeaking(false)
        val clip = microphone.stop()
        when {
            !send -> Unit
            clip == null -> talk.microphoneFailed()
            else -> talk.send(clip)
        }
    }

    fun toggle() {
        if (recording) stop(send = true) else start()
    }

    // Leaving the screen with it held isn't sending what was said so far.
    DisposableEffect(microphone) { onDispose { stop(send = false) } }

    val description = stringResource(if (recording) Res.string.stop_talking else Res.string.hold_to_talk)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(56.dp)
            .focusHighlight(CircleShape)
            .background(if (sending) VigilColors.ControlFaint else VigilColors.Scrim, CircleShape)
            .then(if (recording) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
            .onKeyEvent { event ->
                val press = event.type == KeyEventType.KeyUp && (event.isOk || event.key == Key.Spacebar)
                if (press) toggle()
                press
            }
            .focusable()
            .pointerInput(microphone) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    start()
                    // A finger drifts while talking, so only lifting it ends this.
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    stop(send = true)
                }
            }
            .semantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    toggle()
                    true
                }
            },
    ) {
        Icon(
            VigilIcons.Mic,
            contentDescription = null,
            tint = when {
                recording -> VigilColors.Record
                sending -> Color.White.copy(alpha = 0.4f)
                else -> Color.White
            },
            modifier = Modifier.size(28.dp),
        )
    }
}
