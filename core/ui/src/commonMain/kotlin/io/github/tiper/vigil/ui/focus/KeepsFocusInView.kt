package io.github.tiper.vigil.ui.focus

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusTargetModifierNode
import androidx.compose.ui.focus.Focusability
import androidx.compose.ui.focus.getFocusedRect
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * `verticalScroll`, but what's being typed in stays in sight when the room changes. Turning a phone with its
 * keyboard up leaves a strip of the page, which otherwise could be one with nothing on it.
 */
fun Modifier.verticalScrollKeepingFocus(scroll: ScrollState): Modifier = this then KeepsFocusInView(scroll).verticalScroll(scroll)

private data class KeepsFocusInView(private val scroll: ScrollState) : ModifierNodeElement<KeepsFocusInViewNode>() {
    override fun create() = KeepsFocusInViewNode(scroll)

    override fun update(node: KeepsFocusInViewNode) {
        node.scroll = scroll
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "keepsFocusInView"
    }
}

private class KeepsFocusInViewNode(var scroll: ScrollState) : DelegatingNode(), LayoutAwareModifierNode {
    /** Never holds the focus itself: it's here to say where that is, inside the page. */
    private val focus = delegate(FocusTargetModifierNode(Focusability.Never))
    private var following: Job? = null
    private var room = IntSize.Zero

    override fun onRemeasured(size: IntSize) {
        // Also called for what changes on the page, such as a part unfolding, which is no reason to leave where it was scrolled to.
        val before = room
        room = size
        if (!size.leavesLessThan(before)) return
        following?.cancel()
        following = coroutineScope.launch {
            // The keyboard slides in over many sizes, and only the last one counts.
            delay(SETTLED)
            val field = focus.getFocusedRect() ?: return@launch
            if (field.top >= 0 && field.bottom <= room.height) return@launch
            val spare = ((room.height - field.height) / 2).coerceAtLeast(0f)
            scroll.animateScrollTo((scroll.value + field.top - spare).roundToInt())
        }
    }
}

/** Whether what was in sight in [before] may not be any more. */
internal fun IntSize.leavesLessThan(before: IntSize): Boolean = before != IntSize.Zero && (height < before.height || width != before.width)

private val SETTLED = 150.milliseconds
