package io.github.tiper.vigil

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.scene.Scene

/** What a screen is to the one it opens from, which is what its transition says. */
private enum class Relation {
    /** The next step: comes in from the side, as a page does. */
    Next,

    /** A task on top, left with its close button: rises from below. */
    Task,

    /** A camera: the next step too, but from one to the next the viewer moves the picture itself. */
    Picture,
}

private const val RELATION = "relation"

internal val taskScreen: Map<String, Any> = mapOf(RELATION to Relation.Task)
internal val pictureScreen: Map<String, Any> = mapOf(RELATION to Relation.Picture)

private val Scene<*>.relation get() = metadata[RELATION] as? Relation ?: Relation.Next

private const val DURATION = 300

private fun <T> slide(): FiniteAnimationSpec<T> = tween(DURATION, easing = FastOutSlowInEasing)

private fun <T> fade(): FiniteAnimationSpec<T> = tween(DURATION / 2)

/** One camera to the next: the viewer has moved the picture along already. */
private val swap get() = fadeIn(fade()) togetherWith fadeOut(fade())

internal fun <T : Any> AnimatedContentTransitionScope<Scene<T>>.forward(): ContentTransform {
    val from = initialState.relation
    val to = targetState.relation
    return when {
        from == Relation.Picture && to == Relation.Picture -> swap
        to == Relation.Task && from != Relation.Task -> slideInVertically(slide<IntOffset>()) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished
        else -> slideInHorizontally(slide<IntOffset>()) { it } togetherWith slideOutHorizontally(slide<IntOffset>()) { -it / 4 }
    }
}

internal fun <T : Any> AnimatedContentTransitionScope<Scene<T>>.backward(): ContentTransform {
    val from = initialState.relation
    val to = targetState.relation
    return when {
        from == Relation.Picture && to == Relation.Picture -> swap
        from == Relation.Task && to != Relation.Task -> EnterTransition.None togetherWith slideOutVertically(slide<IntOffset>()) { it }
        else -> slideInHorizontally(slide<IntOffset>()) { -it / 4 } togetherWith slideOutHorizontally(slide<IntOffset>()) { it }
    }
}
