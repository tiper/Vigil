package io.github.tiper.vigil.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.repository.InvalidBackupException
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ImportCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageSizeUseCase
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.SetFootageRetentionUseCase
import io.github.tiper.vigil.domain.usecase.SetQuietHoursUseCase
import io.github.tiper.vigil.domain.usecase.SetShowStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.SetWatchInBackgroundUseCase
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

data class SettingsUiState(
    val hasCameras: Boolean = false,
    val showStreamStats: Boolean = false,
    val watchInBackground: Boolean = false,
    val quietHours: QuietHours? = null,
    /** `null` where this device can't record cameras by itself. */
    val footage: FootageUiState? = null,
)

data class FootageUiState(val retention: FootageRetention, val bytes: Long)

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SettingsViewModel(
    observeCameraWall: ObserveCameraWallUseCase,
    private val setShowStreamStats: SetShowStreamStatsUseCase,
    private val setWatchInBackground: SetWatchInBackgroundUseCase,
    private val setQuietHours: SetQuietHoursUseCase,
    private val exportCameras: ExportCamerasUseCase,
    private val importCameras: ImportCamerasUseCase,
    recordingSupport: RecordingSupportUseCase,
    observeFootageSize: ObserveFootageSizeUseCase,
    private val setFootageRetention: SetFootageRetentionUseCase,
    private val deleteFootage: DeleteFootageUseCase,
) : ViewModel() {

    val state: StateFlow<SettingsUiState> = combine(observeCameraWall(), if (recordingSupport.isSupported) observeFootageSize() else flowOf(null)) { it, footage ->
            SettingsUiState(
                footage = footage?.let { bytes -> FootageUiState(it.settings.retention, bytes) },
                hasCameras = it.cameras.isNotEmpty(),
                showStreamStats = it.settings.showStreamStats,
                watchInBackground = it.settings.watchInBackground,
                quietHours = it.settings.quietHours,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun showStreamStats(show: Boolean) {
        launchCatching { setShowStreamStats(show) }
    }

    fun watchInBackground(watch: Boolean) {
        launchCatching { setWatchInBackground(watch) }
    }

    fun footageRetention(retention: FootageRetention) {
        launchCatching { setFootageRetention(retention) }
    }

    /** Deletes everything this device recorded by itself. */
    suspend fun deleteFootage() = deleteFootage.all()

    fun quietHours(hours: QuietHours?) {
        launchCatching { setQuietHours(hours) }
    }

    /** Every camera, as a file's text. */
    suspend fun backup(): String = exportCameras()

    /** Adds the cameras in a file; `null` if it isn't a camera list. */
    suspend fun restore(backup: String): Int? = try {
        importCameras(backup)
    } catch (e: InvalidBackupException) {
        null
    }
}
