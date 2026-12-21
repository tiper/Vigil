package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.PlatformContext

internal actual fun multicastLock(context: PlatformContext): MulticastLock = MulticastLock.None
