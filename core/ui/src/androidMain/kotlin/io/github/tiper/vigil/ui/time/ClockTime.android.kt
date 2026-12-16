package io.github.tiper.vigil.ui.time

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.text.DateFormat
import java.util.Date
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
actual fun formatDay(at: Instant): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at.toEpochMilliseconds()))

@Composable
actual fun uses24HourClock(): Boolean = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
