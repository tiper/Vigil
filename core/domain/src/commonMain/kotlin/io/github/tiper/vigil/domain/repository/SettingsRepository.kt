package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.ViewSettings
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    fun observeViewSettings(): Flow<ViewSettings>

    suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings)
}
