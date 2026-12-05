package io.github.tiper.vigil.data.platform

import dev.zacsweers.metro.Qualifier
import kotlinx.coroutines.CoroutineDispatcher

@Qualifier
internal annotation class IoDispatcher

/** `Dispatchers.IO` where it exists; the web has a single thread, so it falls back to `Default`. */
internal expect val platformIoDispatcher: CoroutineDispatcher
