package io.github.tiper.vigil.ui.time

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import io.github.tiper.vigil.ui.window.LocalCovered
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSDate
import platform.Foundation.NSSelectorFromString
import platform.UIKit.UIControlEventValueChanged
import platform.UIKit.UIDatePicker
import platform.UIKit.UIDatePickerMode
import platform.UIKit.UIDatePickerStyle
import platform.darwin.NSObject

/** iOS's own wheels, which follow the device's 12 or 24 hours by themselves. */
@OptIn(ExperimentalForeignApi::class, ExperimentalComposeUiApi::class)
@Composable
actual fun TimeChooser(minute: Int, is24Hour: Boolean, onChange: (Int) -> Unit) {
    val changed by rememberUpdatedState(onChange)
    // A control only holds its target weakly.
    val target = remember { WheelTarget { changed(it) } }
    // Short enough for a phone on its side.
    val room = Modifier.fillMaxWidth().height(162.dp)
    if (LocalCovered.current) {
        // It would show through the lock.
        Spacer(room)
        return
    }
    UIKitView(
        factory = {
            UIDatePicker().apply {
                datePickerMode = UIDatePickerMode.UIDatePickerModeTime
                preferredDatePickerStyle = UIDatePickerStyle.UIDatePickerStyleWheels
                NSCalendar.currentCalendar.dateBySettingHour(minute / 60L, (minute % 60).toLong(), 0, NSDate(), 0u)?.let { setDate(it) }
                addTarget(target, NSSelectorFromString("turned:"), UIControlEventValueChanged)
            }
        },
        modifier = room,
        // Otherwise it lies under a hole cut in the dialog, with the page behind showing through the wheels.
        properties = UIKitInteropProperties(placedAsOverlay = true, isNativeAccessibilityEnabled = true),
    )
}

@OptIn(BetaInteropApi::class)
private class WheelTarget(private val onChange: (Int) -> Unit) : NSObject() {
    @ObjCAction
    fun turned(picker: UIDatePicker) {
        val at = NSCalendar.currentCalendar.components(NSCalendarUnitHour or NSCalendarUnitMinute, fromDate = picker.date)
        onChange((at.hour * 60 + at.minute).toInt())
    }
}
