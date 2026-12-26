package com.agentdock.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

// The app's few movements, all short and small. Android's "Remove animations" switches them off.

/** From one page to the next: a short slide with a fade. [forward] is false on the way back, and null between equals, which only fade. */
internal fun turn(forward: Boolean?): ContentTransform {
    val side = when (forward) { null -> 0; true -> 1; false -> -1 }
    return (fadeIn(tween(200, 40)) + slideInHorizontally(tween(240)) { it / 12 * side }) togetherWith
        (fadeOut(tween(110)) + slideOutHorizontally(tween(240)) { -it / 12 * side })
}

internal val AT_ONCE = EnterTransition.None togetherWith ExitTransition.None

/** Gives way a little while a finger is on it. */
@Composable
internal fun Modifier.press(source: InteractionSource): Modifier {
    val down by source.collectIsPressedAsState()
    val zoom by animateFloatAsState(if (down) 0.97f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "press")
    return graphicsLayer { scaleX = zoom; scaleY = zoom }
}

/** A small hop each time [state] changes. */
@Composable
internal fun Modifier.hop(state: Any?): Modifier {
    val zoom = remember { Animatable(1f) }
    var last by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (last == state) return@LaunchedEffect
        last = state
        zoom.snapTo(0.82f)
        zoom.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
    }
    return graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }
}

/** Fades in when it is first shown; with [grow] it also makes its own room. */
@Composable
internal fun Appear(grow: Boolean = false, content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(shown, enter = if (grow) fadeIn(tween(220)) + expandVertically(tween(220)) else fadeIn(tween(220))) { content() }
}
