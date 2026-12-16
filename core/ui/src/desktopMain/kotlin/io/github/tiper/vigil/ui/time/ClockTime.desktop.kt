package io.github.tiper.vigil.ui.time

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
actual fun formatDay(at: Instant): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at.toEpochMilliseconds()))

/** Java has no setting for it, only each locale's custom, where an "a" stands for AM and PM. */
@Composable
actual fun uses24HourClock(): Boolean = remember { (DateFormat.getTimeInstance(DateFormat.SHORT) as? SimpleDateFormat)?.toPattern()?.contains('a') != true }
