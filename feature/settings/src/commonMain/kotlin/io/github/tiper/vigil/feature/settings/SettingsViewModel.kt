package io.github.tiper.vigil.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.diagnostics.cause
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.repository.InvalidBackupException
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ImportCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageSizeUseCase
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.RetentionDeletesUseCase
import io.github.tiper.vigil.domain.usecase.SetFootageRetentionUseCase
import io.github.tiper.vigil.domain.usecase.SetQuietHoursUseCase
import io.github.tiper.vigil.domain.usecase.SetShowStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.SetWatchInBackgroundUseCase
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn

data class SettingsUiState(
    /** Until what was chosen is known: rows that come and go with it would push the rest about. */
    val isLoading: Boolean = true,
    val hasCameras: Boolean = false,
    val showStreamStats: Boolean = false,
    val watchInBackground: Boolean = false,
    val quietHours: QuietHours? = null,
    val isLocked: Boolean = false,
    /** `null` where this device can't record cameras by itself. */
    val footage: FootageUiState? = null,
)

/** @param bytes how much there is, or `null` while it's being added up, or when it can't be. */
data class FootageUiState(val retention: FootageRetention, val bytes: Long?)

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
    private val retentionDeletes: RetentionDeletesUseCase,
    private val deleteFootage: DeleteFootageUseCase,
    lock: AppLock,
) : ViewModel() {

    val state: StateFlow<SettingsUiState> = combine(
        observeCameraWall(),
        if (recordingSupport.isSupported) observeFootageSize().onStart<Long?> { emit(null) } else flowOf(null),
        lock.isEnabled,
    ) { it, bytes, isLocked ->
            SettingsUiState(
                isLoading = false,
                footage = if (recordingSupport.isSupported) FootageUiState(it.settings.retention, bytes) else null,
                hasCameras = it.cameras.isNotEmpty(),
                showStreamStats = it.settings.showStreamStats,
                watchInBackground = it.settings.watchInBackground,
                quietHours = it.settings.quietHours,
                isLocked = isLocked,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    private val _notSaved = Channel<Unit>(Channel.CONFLATED)

    /** Each time a setting couldn't be kept, as on a full disk, to say so: its row still shows what's kept. */
    val notSaved: Flow<Unit> = _notSaved.receiveAsFlow()

    private fun save(block: suspend () -> Unit) {
        launchCatching(onFailure = { _notSaved.trySend(Unit) }) { block() }
    }

    fun showStreamStats(show: Boolean) = save { setShowStreamStats(show) }

    fun watchInBackground(watch: Boolean) = save { setWatchInBackground(watch) }

    private val _retentionToConfirm = MutableStateFlow<FootageRetention?>(null)

    /** Chosen, but it would delete recordings there are now: a slip of the finger in a list mustn't cost anyone those. */
    val retentionToConfirm: StateFlow<FootageRetention?> = _retentionToConfirm.asStateFlow()

    /** Keeps recordings within [retention], asking first through [retentionToConfirm] if that deletes any, or when it can't tell. */
    fun chooseRetention(retention: FootageRetention) = save {
        if (catching { retentionDeletes(retention) }.getOrDefault(true)) _retentionToConfirm.value = retention else setFootageRetention(retention)
    }

    fun confirmRetention() {
        val retention = _retentionToConfirm.getAndUpdate { null } ?: return
        save { setFootageRetention(retention) }
    }

    fun dismissRetention() {
        _retentionToConfirm.value = null
    }

    /** Deletes everything this device recorded by itself, and the recordings that couldn't be saved. @return whether all of it went. */
    suspend fun deleteFootage(): Boolean = catching { deleteFootage.all() }.onFailure { Diagnostics.problem(it, "ui") }.isSuccess

    fun quietHours(hours: QuietHours?) = save { setQuietHours(hours) }

    /** Every camera, as a file's text. */
    suspend fun backup(): String = exportCameras()

    /** Adds the cameras in a file. @return how many, or what went wrong: an [InvalidBackupException] if it isn't a camera list. */
    suspend fun restore(backup: String): Result<Int> = catching { importCameras(backup) }.onFailure {
        // What's wrong with a file isn't logged, as it can quote the file, sign-ins included.
        // Of the rest only the kind, as the message can name a folder, and with it whose computer this is.
        if (it !is InvalidBackupException) Diagnostics.note("ui", "Cameras not imported: ${cause(it)}")
    }
}
