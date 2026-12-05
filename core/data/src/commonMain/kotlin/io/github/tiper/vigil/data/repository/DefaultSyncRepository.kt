package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.sync.EngineSync
import io.github.tiper.vigil.data.sync.SyncLocalDataSource
import io.github.tiper.vigil.data.sync.UnavailableSync
import io.github.tiper.vigil.data.sync.syncPlatform
import io.github.tiper.vigil.domain.repository.SyncRepository
import io.github.tiper.vigil.sync.SyncStore
import kotlinx.coroutines.CoroutineDispatcher

/** Sync by the app itself where it has sockets, or not at all in a browser. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultSyncRepository(
    store: SyncStore,
    local: SyncLocalDataSource,
    context: PlatformContext,
    @param:IoDispatcher ioDispatcher: CoroutineDispatcher,
) : SyncRepository by (
    syncPlatform(context, ioDispatcher)?.let { EngineSync(it, store, local) } ?: UnavailableSync
)
