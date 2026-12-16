package io.github.tiper.vigil.ui.time

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private fun localDate(millis: Double): String = js("new Date(millis).toLocaleDateString(undefined, { dateStyle: 'medium' })")

@OptIn(ExperimentalTime::class)
actual fun formatDay(at: Instant): String = localDate(at.toEpochMilliseconds().toDouble())

private fun hour12(): Boolean = js("new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hour12 === true")

@Composable
actual fun uses24HourClock(): Boolean = remember { !hour12() }
