package io.github.tiper.vigil

import android.content.Context
import io.github.tiper.vigil.data.sync.deviceName

/** What this device calls itself as a camera: the same name it starts with in sync. */
val Context.deviceName: String get() = deviceName(this)
