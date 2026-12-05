package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.first

/**
 * Moves a camera among the cameras currently shown ([visible]), which may be a filtered subset.
 * Cameras outside that subset keep their positions.
 */
@Inject
class MoveCameraUseCase(private val repository: CameraRepository) {

    enum class Direction { Earlier, Later }

    /** One step earlier or later. */
    suspend operator fun invoke(id: CameraId, direction: Direction, visible: List<CameraId>) {
        val from = visible.indexOf(id)
        if (from >= 0) invoke(id, if (direction == Direction.Earlier) from - 1 else from + 1, visible)
    }

    /** To the place [to] among the [visible] cameras. */
    suspend operator fun invoke(id: CameraId, to: Int, visible: List<CameraId>) {
        val from = visible.indexOf(id)
        if (from < 0 || to !in visible.indices) return

        val reorderedVisible = visible.toMutableList().apply { add(to, removeAt(from)) }
        val visibleSet = visible.toSet()
        val remaining = reorderedVisible.iterator()
        val all = repository.observeCameras().first().map { it.id }
        // Visible cameras take the slots they occupied before, in their new order.
        repository.reorder(all.map { if (it in visibleSet) remaining.next() else it })
    }
}
