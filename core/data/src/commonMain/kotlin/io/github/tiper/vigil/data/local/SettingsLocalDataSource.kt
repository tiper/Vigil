package io.github.tiper.vigil.data.local

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.ViewSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Inject
internal class SettingsLocalDataSource(
    private val store: KeyValueStore,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun read(): ViewSettings = withContext(ioDispatcher) {
        val entity = store.read(KEY)?.let { runCatching { json.decodeFromString<SettingsEntity>(it) }.getOrNull() }
        entity?.toDomain() ?: ViewSettings()
    }

    suspend fun write(settings: ViewSettings) = withContext(ioDispatcher) {
        store.write(
            KEY,
            json.encodeToString(
                SettingsEntity(
                    layout = settings.layout.name,
                    group = settings.group,
                    groupOrder = settings.groupOrder,
                    showStreamStats = settings.showStreamStats,
                    watchInBackground = settings.watchInBackground,
                    quietFrom = settings.quietHours?.start,
                    quietUntil = settings.quietHours?.end,
                    aimTipSeen = settings.aimTipSeen,
                    recording = settings.recording.entries.associate { (camera, mode) -> camera.value to mode.name },
                    ownAlerts = settings.ownAlerts.entries.associate { (camera, alerts) -> camera.value to alerts.toEntity() },
                    alertsTakenOver = settings.alertsTakenOver,
                    footageGigabytes = settings.retention.maxGigabytes,
                    footageDays = settings.retention.maxDays,
                ),
            ),
        )
    }

    private fun SettingsEntity.toDomain() = ViewSettings(
        layout = GridLayout.entries.firstOrNull { it.name == layout } ?: GridLayout.Auto,
        group = group,
        groupOrder = groupOrder,
        showStreamStats = showStreamStats,
        watchInBackground = watchInBackground,
        quietHours = if (quietFrom != null && quietUntil != null) QuietHours(quietFrom, quietUntil) else null,
        aimTipSeen = aimTipSeen,
        recording = recording.mapNotNull { (camera, mode) ->
            RecordingMode.entries.firstOrNull { it.name == mode && it != RecordingMode.Off }?.let { CameraId(camera) to it }
        }.toMap(),
        ownAlerts = ownAlerts.entries.associate { (camera, alerts) -> CameraId(camera) to alerts.toDomain() },
        alertsTakenOver = alertsTakenOver,
        retention = FootageRetention(footageGigabytes ?: FootageRetention().maxGigabytes, footageDays),
    )

    @Serializable
    private data class SettingsEntity(
        val layout: String,
        val group: String? = null,
        val groupOrder: List<String> = emptyList(),
        val showStreamStats: Boolean = false,
        val watchInBackground: Boolean = false,
        val quietFrom: Int? = null,
        val quietUntil: Int? = null,
        val aimTipSeen: Boolean = false,
        val recording: Map<String, String> = emptyMap(),
        val ownAlerts: Map<String, CameraEntity.Motion> = emptyMap(),
        val alertsTakenOver: Boolean = false,
        val footageGigabytes: Int? = null,
        val footageDays: Int? = null,
    )

    private companion object {
        const val KEY = "settings.json"
    }
}
