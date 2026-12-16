package io.github.tiper.vigil.ui.chrome

import platform.UIKit.UIAccessibilityIsSwitchControlRunning
import platform.UIKit.UIAccessibilityIsVoiceOverRunning

internal actual fun needsControlsInSight(): Boolean = UIAccessibilityIsVoiceOverRunning() || UIAccessibilityIsSwitchControlRunning()
