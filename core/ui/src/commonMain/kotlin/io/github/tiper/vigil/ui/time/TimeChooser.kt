package io.github.tiper.vigil.ui.time

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.ui.window.LARGE_TEXT

/** Chooses a time of day, in minutes since midnight, the way the device does it: for a dialog. */
@Composable
expect fun TimeChooser(minute: Int, is24Hour: Boolean, onChange: (Int) -> Unit)

/** A clock to turn, or two boxes to type in where the clock wouldn't fit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClockTimeChooser(minute: Int, is24Hour: Boolean, onChange: (Int) -> Unit) {
    val picker = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = is24Hour)
    val changed by rememberUpdatedState(onChange)
    LaunchedEffect(picker) { snapshotFlow { picker.hour * 60 + picker.minute }.collect { changed(it) } }
    val height = LocalWindowInfo.current.containerDpSize.height
    Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        if (height < ROOM_FOR_CLOCK || LocalDensity.current.fontScale > LARGE_TEXT) TimeInput(picker) else TimePicker(picker)
    }
}

private val ROOM_FOR_CLOCK = 560.dp
