package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.groups
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.first

/** Puts a group somewhere else among the groups, on this device only. */
@Inject
class MoveGroupUseCase(
    private val cameras: CameraRepository,
    private val settings: SettingsRepository,
) {
    suspend operator fun invoke(group: String, to: Int) {
        val all = cameras.observeCameras().first()
        settings.updateViewSettings {
            val groups = all.groups(it.groupOrder)
            val from = groups.indexOf(group)
            if (from < 0 || from == to || to !in groups.indices) it
            else it.copy(groupOrder = groups.toMutableList().apply { add(to, removeAt(from)) })
        }
    }
}
