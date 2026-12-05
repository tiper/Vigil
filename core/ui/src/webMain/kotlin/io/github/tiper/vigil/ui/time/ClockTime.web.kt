package io.github.tiper.vigil.ui.time

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private fun localDate(millis: Double): String = js("new Date(millis).toLocaleDateString(undefined, { dateStyle: 'medium' })")

@OptIn(ExperimentalTime::class)
actual fun formatDay(at: Instant): String = localDate(at.toEpochMilliseconds().toDouble())
