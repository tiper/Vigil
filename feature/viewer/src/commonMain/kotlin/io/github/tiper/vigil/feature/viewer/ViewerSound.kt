package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.control_sound
import io.github.tiper.vigil.feature.viewer.resources.control_talk
import io.github.tiper.vigil.feature.viewer.resources.hold_to_talk
import io.github.tiper.vigil.feature.viewer.resources.sound_off
import io.github.tiper.vigil.feature.viewer.resources.sound_on
import io.github.tiper.vigil.feature.viewer.resources.stop_talking
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.feed.AudioPlayer
import io.github.tiper.vigil.ui.feed.Microphone
import io.github.tiper.vigil.ui.feed.rememberMicrophone
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.isOk
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.window.LocalPictureInPicture
import io.github.tiper.vigil.ui.window.seen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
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

/** [SoundButton] with its name, there from the start: whether a camera sends sound takes a moment to find out. */
@Composable
internal fun NamedSound(viewModel: CameraViewerViewModel) {
    val hasAudio by viewModel.hasAudio.collectAsStateWithLifecycle()
    val soundOn by viewModel.soundOn.collectAsStateWithLifecycle()
    val heard = hasAudio && soundOn
    NamedControl(
        if (heard) VigilIcons.VolumeUp else VigilIcons.VolumeOff,
        stringResource(Res.string.control_sound),
        stringResource(if (heard) Res.string.sound_off else Res.string.sound_on),
        onClick = viewModel::toggleSound,
        on = heard,
        enabled = hasAudio,
    )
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
 * Talking to the camera, whichever button it's done with: turning the phone takes away the one under
 * the finger and brings another, and what was said mustn't go with it.
 */
@Stable
internal class Talking(
    private val talk: ViewerTalk,
    val microphone: Microphone,
    private val chrome: ChromeState,
    private val haptics: HapticFeedback,
    private val scope: CoroutineScope,
) {
    var recording by mutableStateOf(false)
        private set

    /** By a finger, whose lifting ends it, rather than started with a press and ended with another. */
    private var held = false

    /** The picture is down to the small window, which has no Talk button and nothing said goes out from. */
    var small = false

    fun start(held: Boolean = false) {
        if (recording || talk.sending.value) return
        when {
            !microphone.isAllowed -> microphone.request { talk.microphoneRefused() }
            microphone.start() -> {
                this.held = held
                recording = true
                chrome.hold()
                talk.setSpeaking(true)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            else -> talk.microphoneFailed()
        }
    }

    fun stop(send: Boolean) {
        if (!recording) return
        recording = false
        chrome.release()
        talk.setSpeaking(false)
        val clip = microphone.stop()
        when {
            // However it ends: a finger can still lift off the panel fading out behind the small window.
            !send || small -> Unit
            clip == null -> talk.microphoneFailed()
            else -> talk.send(clip)
        }
    }

    /**
     * The finger has lifted, or its touch was [takenAway], which isn't letting go and sends nothing, unless
     * it's because the button went: [buttonGone] decides that. Decided once the change is done: by then a
     * screen that's closing has been stopped by [rememberTalking], and [small] is set.
     */
    fun letGo(takenAway: Boolean) {
        scope.launch {
            // Compose takes the touch away first, then says that the button has gone.
            if (takenAway) yield()
            stop(send = !takenAway)
        }
    }

    fun toggle() {
        if (recording) stop(send = true) else start()
    }

    /**
     * Stops when the system takes the microphone away, for a call say. That isn't letting go, so nothing is
     * sent, Talk doesn't start again by itself, and the user is told.
     */
    suspend fun stopWhenInterrupted() = microphone.interruptions.collect {
        if (!recording) return@collect
        stop(send = false)
        talk.microphoneFailed()
    }

    /** How many Talk buttons are on screen: turning the phone brings one before the last goes. */
    private var buttons = 0

    fun buttonShown() {
        buttons++
    }

    /**
     * A Talk button has gone. From under the finger, whose lifting nobody will see now, what was said so
     * far is sent, unless the picture went [small]. Started with a key or a screen reader, it stops with
     * the last button, as there's nothing left to stop it with. Decided once the change is done, so which
     * button went first doesn't matter, and not at all when it's the screen that goes: [rememberTalking]
     * stops it.
     */
    fun buttonGone() {
        buttons--
        scope.launch {
            when {
                held -> stop(send = true)
                buttons == 0 -> stop(send = false)
            }
        }
    }
}

/** `null` where there's no microphone to talk into. */
@Composable
internal fun rememberTalking(talk: ViewerTalk, chrome: ChromeState, microphone: Microphone? = rememberMicrophone()): Talking? {
    if (microphone == null) return null
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val talking = remember(talk, microphone, chrome) { Talking(talk, microphone, chrome, haptics, scope) }
    LaunchedEffect(talking) { talking.stopWhenInterrupted() }
    // Leaving the screen or the app sends nothing. By the lifecycle, which says so before navigation takes the
    // button away, which looks like letting go.
    LifecycleStartEffect(talking) { onStopOrDispose { talking.stop(send = false) } }
    return talking
}

/**
 * Records while held, and plays that on the camera's speaker when let go; shown for cameras with
 * one. Screen readers and keyboards start and stop it with two presses instead.
 */
@Composable
internal fun TalkButton(talk: ViewerTalk, talking: Talking?, named: Boolean) {
    if (talking == null) return
    val speaker by talk.speaker.collectAsStateWithLifecycle()
    val sending by talk.sending.collectAsStateWithLifecycle()
    val recording = talking.recording
    if (speaker == null) return

    DisposableEffect(talking) {
        talking.buttonShown()
        onDispose { talking.buttonGone() }
    }

    val description = stringResource(if (recording) Res.string.stop_talking else Res.string.hold_to_talk)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .then(if (named) Modifier else Modifier.size(56.dp))
            .focusHighlight(if (named) RoundedCornerShape(16.dp) else CircleShape)
            .then(
                when {
                    named -> Modifier
                    sending -> Modifier.background(VigilColors.ControlFaint, CircleShape)
                    else -> Modifier.background(VigilColors.Control, CircleShape)
                },
            )
            .then(if (recording && !named) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
            .holdToTalk(talking, description),
    ) {
        if (named) {
            NamedFace(VigilIcons.Mic, stringResource(Res.string.control_talk), on = recording, enabled = !sending)
            return@Box
        }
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

/** Talks for as long as a finger is down. A key, or a screen reader's press, starts and the next one stops. */
private fun Modifier.holdToTalk(talking: Talking, description: String): Modifier = this
    .onKeyEvent { event ->
        val press = event.type == KeyEventType.KeyUp && (event.isOk || event.key == Key.Spacebar)
        if (press) talking.toggle()
        press
    }
    .focusable()
    .pointerInput(talking) {
        awaitEachGesture {
            awaitFirstDown().consume()
            talking.start(held = true)
            // A finger drifts while talking, so only lifting it ends this.
            var takenAway: Boolean
            do {
                val event = awaitPointerEvent()
                // Compose ends a touch that's taken away with a release that's already consumed.
                takenAway = event.changes.all { it.isConsumed }
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            talking.letGo(takenAway)
        }
    }
    .clearAndSetSemantics {
        contentDescription = description
        role = Role.Button
        onClick {
            talking.toggle()
            true
        }
    }
