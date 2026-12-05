package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow

@Inject
class ObserveViewSettingsUseCase(private val repository: SettingsRepository) {
    operator fun invoke(): Flow<ViewSettings> = repository.observeViewSettings()
}

@Inject
class SetGridLayoutUseCase(private val repository: SettingsRepository) {
    suspend operator fun invoke(layout: GridLayout) = repository.updateViewSettings { it.copy(layout = layout) }
}

@Inject
class SelectGroupUseCase(private val repository: SettingsRepository) {
    suspend operator fun invoke(group: String?) = repository.updateViewSettings { it.copy(group = group) }
}

@Inject
class SetShowStreamStatsUseCase(private val repository: SettingsRepository) {
    suspend operator fun invoke(show: Boolean) = repository.updateViewSettings { it.copy(showStreamStats = show) }
}

@Inject
class SetWatchInBackgroundUseCase(private val repository: SettingsRepository) {
    suspend operator fun invoke(watch: Boolean) = repository.updateViewSettings { it.copy(watchInBackground = watch) }
}

@Inject
class MarkAimTipSeenUseCase(private val repository: SettingsRepository) {
    suspend operator fun invoke() = repository.updateViewSettings { it.copy(aimTipSeen = true) }
}

@Inject
class SetQuietHoursUseCase(private val repository: SettingsRepository) {
    suspend operator fun invoke(hours: QuietHours?) = repository.updateViewSettings { it.copy(quietHours = hours) }
}
