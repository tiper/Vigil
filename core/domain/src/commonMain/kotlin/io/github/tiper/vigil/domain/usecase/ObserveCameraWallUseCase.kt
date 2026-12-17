package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.model.groups
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Cameras in display order, filtered by the selected group, plus the settings that produced them. */
@Inject
class ObserveCameraWallUseCase(
    private val cameras: CameraRepository,
    private val settings: SettingsRepository,
) {
    data class CameraWall(
        val cameras: List<Camera>,
        val groups: List<String>,
        val settings: ViewSettings,
    )

    operator fun invoke(): Flow<CameraWall> =
        combine(cameras.observeCameras(), settings.observeViewSettings()) { all, settings ->
            val groups = all.groups(settings.groupOrder)
            // A group that no longer has cameras falls back to "all".
            val group = settings.group?.takeIf { it in groups }
            CameraWall(
                cameras = if (group == null) all else all.filter { it.group == group },
                groups = groups,
                settings = settings.copy(group = group),
            )
        }
}
