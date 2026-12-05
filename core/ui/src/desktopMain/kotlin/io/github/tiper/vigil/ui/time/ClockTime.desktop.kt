package io.github.tiper.vigil.ui.time

import java.text.DateFormat
import java.util.Date
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
actual fun formatDay(at: Instant): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at.toEpochMilliseconds()))
