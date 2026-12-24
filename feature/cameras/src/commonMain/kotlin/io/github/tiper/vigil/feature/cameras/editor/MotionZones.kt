package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.tiper.vigil.domain.model.MotionGrid
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.motion_zone_cell
import io.github.tiper.vigil.feature.cameras.resources.motion_zones
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_clear
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_hint
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_no_picture
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.feed.decodeStill
import kotlin.math.ceil
import kotlin.math.hypot
import org.jetbrains.compose.resources.stringResource

private const val DEFAULT_RATIO = 16f / 9f

/** The longest side to decode a still at to learn its shape, in pixels. */
private const val SHAPE_SIDE = 640

private class Still(val jpeg: ByteArray?, val ratio: Float)

/** Paints the parts of a still of the camera to leave out of motion detection. */
@Composable
internal fun MotionZonesScreen(form: CameraForm, picture: suspend () -> ByteArray?, onChangeForm: FormChange, onClose: () -> Unit) {
    val ignored = form.motion.ignored
    val orientation = form.orientation
    val onChange = { ignored: Set<Int> -> onChangeForm { it.copy(motion = it.motion.copy(ignored = ignored)) } }
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = onClose)
    val still by produceState<Still?>(null) {
        val jpeg = picture()
        // Decoded, not only measured: a damaged picture can still say its size.
        val decoded = jpeg?.let { decodeStill(it, SHAPE_SIDE) }
        value = Still(jpeg.takeIf { decoded != null }, decoded?.let { it.width.toFloat() / it.height } ?: DEFAULT_RATIO)
    }
    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.motion_zones), onClose) {
                if (ignored.isNotEmpty()) {
                    TextButton(onClick = { onChange(emptySet()) }) { Text(stringResource(Res.string.motion_zones_clear)) }
                }
            }
        },
    ) { padding ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
        ) {
            val ratio = (still?.ratio ?: DEFAULT_RATIO).let { if (orientation.isSideways) 1 / it else it }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = 720.dp)
                    .aspectRatio(ratio)
                    .clip(MaterialTheme.shapes.medium)
                    .background(Color.Black),
            ) {
                val loaded = still
                when {
                    loaded == null -> CircularProgressIndicator()
                    loaded.jpeg != null -> JpegImage(
                        jpeg = loaded.jpeg,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        orientation = orientation,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                if (loaded != null) ZoneCells(ignored, orientation, onChange, Modifier.matchParentSize())
            }
            Text(
                stringResource(if (still?.let { it.jpeg == null } == true) Res.string.motion_zones_no_picture else Res.string.motion_zones_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A finger paints across the squares; the first one it lands on says whether it adds or clears. */
@Composable
private fun ZoneCells(ignored: Set<Int>, orientation: PictureOrientation, onChange: (Set<Int>) -> Unit, modifier: Modifier) {
    val tint = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
    val line = Color.White.copy(alpha = 0.3f)
    val current by rememberUpdatedState(ignored)
    val side = MotionGrid.SIDE
    Box(modifier) {
        Canvas(
            Modifier.matchParentSize().pointerInput(orientation) {
                fun cell(position: Offset): Int = MotionGrid.cell(
                    column = (position.x / size.width * side).toInt().coerceIn(0, side - 1),
                    row = (position.y / size.height * side).toInt().coerceIn(0, side - 1),
                    turned = orientation,
                )
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val adding = cell(down.position) !in current
                    var cells = current.let { if (adding) it + cell(down.position) else it - cell(down.position) }
                    onChange(cells)
                    down.consume()
                    var last = down.position
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        // A fast finger moves many squares between two events.
                        val step = minOf(size.width, size.height) / side / 2f
                        val steps = ceil(hypot(change.position.x - last.x, change.position.y - last.y) / step).toInt().coerceAtLeast(1)
                        val passed = (1..steps).map { cell(last + (change.position - last) * (it.toFloat() / steps)) }
                        val painted = if (adding) cells + passed else cells - passed.toSet()
                        if (painted != cells) onChange(painted)
                        cells = painted
                        last = change.position
                        change.consume()
                    }
                }
            },
        ) {
            val cellSize = Size(size.width / side, size.height / side)
            for (row in 0 until side) {
                for (column in 0 until side) {
                    if (MotionGrid.cell(column, row, orientation) in ignored) {
                        drawRect(tint, Offset(column * cellSize.width, row * cellSize.height), cellSize)
                    }
                }
            }
            for (i in 1 until side) {
                drawLine(line, Offset(i * cellSize.width, 0f), Offset(i * cellSize.width, size.height))
                drawLine(line, Offset(0f, i * cellSize.height), Offset(size.width, i * cellSize.height))
            }
        }
        // Painting means nothing to a screen reader, so each square can also be turned on its own.
        Column(Modifier.matchParentSize()) {
            repeat(side) { row ->
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    repeat(side) { column ->
                        val cell = MotionGrid.cell(column, row, orientation)
                        val description = stringResource(Res.string.motion_zone_cell, row + 1, column + 1)
                        Box(
                            Modifier.weight(1f).fillMaxHeight().semantics {
                                contentDescription = description
                                role = Role.Checkbox
                                toggleableState = ToggleableState(cell in current)
                                onClick {
                                    onChange(if (cell in current) current - cell else current + cell)
                                    true
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
