package io.github.tiper.vigil.feature.lock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.feature.lock.resources.Res
import io.github.tiper.vigil.feature.lock.resources.lock_pin
import io.github.tiper.vigil.feature.lock.resources.lock_title
import io.github.tiper.vigil.feature.lock.resources.lock_unlock
import io.github.tiper.vigil.feature.lock.resources.lock_use_device
import io.github.tiper.vigil.feature.lock.resources.lock_wait
import io.github.tiper.vigil.feature.lock.resources.lock_wrong_pin
import io.github.tiper.vigil.ui.lock.rememberDeviceUnlock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Shows [content], with the lock screen over it while the app lock is closed. Nothing of the app
 * starts until the first unlock; after that it stays composed underneath, so unlocking again
 * returns to the same place.
 */
@Composable
fun AppLockHost(viewModel: AppLockViewModel = metroViewModel(), content: @Composable () -> Unit) {
    val state by viewModel.lockState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onHidden() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onShown() }
    var opened by remember { mutableStateOf(false) }
    if (state == AppLock.State.Unlocked) opened = true
    Box(Modifier.fillMaxSize()) {
        if (opened) content()
        if (state != AppLock.State.Unlocked) {
            // Opaque and in front, so nothing behind it shows or takes a tap.
            Surface(Modifier.fillMaxSize()) {
                if (state == AppLock.State.Locked) LockScreen(viewModel)
            }
        }
    }
}

@Composable
private fun LockScreen(viewModel: AppLockViewModel) {
    val entry by viewModel.entry.collectAsStateWithLifecycle()
    val title = stringResource(Res.string.lock_title)
    val deviceUnlock = rememberDeviceUnlock(title)
    val unlockWithDevice = deviceUnlock?.let { unlock -> { unlock { ok -> if (ok) viewModel.unlockedByDevice() } } }
    val focus = remember { FocusRequester() }
    // Back mustn't move the screens behind the lock.
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = true, onBackCompleted = {})
    LaunchedEffect(Unit) {
        // The quickest way in, where there is one; the PIN is there if it's dismissed.
        if (unlockWithDevice != null) unlockWithDevice() else runCatching { focus.requestFocus() }
    }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(entry.problem) {
        if (entry.problem is AppLock.Attempt.WrongPin) {
            shake.snapTo(SHAKE_DISTANCE)
            shake.animateTo(0f, spring(dampingRatio = 0.2f, stiffness = Spring.StiffnessHigh))
        }
    }
    // The keyboard takes half a phone in landscape.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        OutlinedTextField(
            value = entry.pin,
            onValueChange = viewModel::updatePin,
            label = { Text(stringResource(Res.string.lock_pin)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { viewModel.unlock() }),
            isError = entry.problem != null,
            supportingText = entry.problem?.let { problem -> { Text(problemText(problem), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
            modifier = Modifier
                .widthIn(max = 320.dp)
                .fillMaxWidth()
                .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
                .focusRequester(focus),
        )
        Button(onClick = viewModel::unlock, enabled = entry.pin.isNotEmpty() && !entry.isChecking) {
            Text(stringResource(Res.string.lock_unlock))
        }
        if (unlockWithDevice != null) {
            OutlinedButton(onClick = unlockWithDevice) { Text(stringResource(Res.string.lock_use_device)) }
        }
    }
}

private const val SHAKE_DISTANCE = 12f

@Composable
private fun problemText(problem: AppLock.Attempt): String = when (problem) {
    is AppLock.Attempt.WrongPin -> pluralStringResource(Res.plurals.lock_wrong_pin, problem.attemptsLeft, problem.attemptsLeft)
    is AppLock.Attempt.Wait -> {
        val total = problem.duration.inWholeSeconds.toInt().coerceAtLeast(1)
        val seconds by produceState(total, problem) {
            while (value > 1) {
                delay(1.seconds)
                value--
            }
        }
        pluralStringResource(Res.plurals.lock_wait, seconds, seconds)
    }
    AppLock.Attempt.Unlocked -> ""
}
