package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.local.SettingsLocalDataSource
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultSettingsRepository(
    private val localDataSource: SettingsLocalDataSource,
) : SettingsRepository {
    private val mutex = Mutex()
    private val cache = MutableStateFlow<ViewSettings?>(null)

    override fun observeViewSettings(): Flow<ViewSettings> =
        cache.onStart { mutex.withLock { loadLocked() } }.filterNotNull()

    override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = mutex.withLock {
        val current = loadLocked()
        val updated = transform(current)
        if (updated == current) return@withLock
        localDataSource.write(updated)
        cache.value = updated
    }

    private suspend fun loadLocked(): ViewSettings =
        cache.value ?: localDataSource.read().also { cache.value = it }
}
