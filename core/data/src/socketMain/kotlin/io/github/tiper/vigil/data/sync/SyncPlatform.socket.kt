package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncDiscovery
import kotlinx.coroutines.CoroutineDispatcher

internal actual fun syncPlatform(context: PlatformContext, dispatcher: CoroutineDispatcher): SyncPlatform? =
    SyncPlatform(KtorSyncNetwork(dispatcher), syncDiscovery(context), secureRandom, deviceName(context))

internal expect fun syncDiscovery(context: PlatformContext): SyncDiscovery

internal expect val secureRandom: SecureRandom

internal expect fun deviceName(context: PlatformContext): String
