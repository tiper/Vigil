package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.PlatformContext

internal actual fun networkChanges(context: PlatformContext): NetworkChanges = NetworkChanges.None
