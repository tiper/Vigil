package io.github.tiper.vigil.ui.time

import androidx.compose.runtime.Composable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970

@OptIn(ExperimentalTime::class)
actual fun formatDay(at: Instant): String = NSDateFormatter().apply {
    dateStyle = NSDateFormatterMediumStyle
    timeStyle = NSDateFormatterNoStyle
}.stringFromDate(NSDate.dateWithTimeIntervalSince1970(at.toEpochMilliseconds() / 1000.0))

/** "j" asks for hours as the device shows them, which has an "a" where that's with AM and PM. */
@Composable
actual fun uses24HourClock(): Boolean =
    NSDateFormatter.dateFormatFromTemplate("j", options = 0u, locale = NSLocale.currentLocale)?.contains('a') != true
