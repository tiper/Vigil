package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.data.PlatformContext
import kotlinx.coroutines.CoroutineDispatcher

internal actual fun syncPlatform(context: PlatformContext, dispatcher: CoroutineDispatcher): SyncPlatform? = null
