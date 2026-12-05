package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.PlatformContext

internal actual fun serviceFinder(context: PlatformContext): ServiceFinder = ServiceFinder.None
