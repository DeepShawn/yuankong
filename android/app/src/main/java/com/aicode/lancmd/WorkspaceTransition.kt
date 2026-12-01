package com.aicode.lancmd

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.tesseraui.Tessera
import com.tesseraui.TesseraMotion

@Composable
internal fun <T> WorkspaceTransition(
    destination: T,
    modifier: Modifier = Modifier,
    direction: (from: T, to: T) -> Int,
    content: @Composable () -> Unit
) {
    val reduceMotion = Tessera.reduceMotion
    var previous by remember { mutableStateOf(destination) }
    val offset = remember(destination) { direction(previous, destination) }
    val progress = remember(destination, reduceMotion) {
        Animatable(if (previous == destination || reduceMotion) 1f else 0f)
    }
    SideEffect { previous = destination }
    LaunchedEffect(progress) {
        if (progress.value < 1f) {
            progress.animateTo(1f, tween(280, easing = TesseraMotion.EaseStandard))
        }
    }
    // Draw only the current pane, so an outgoing tool or command button cannot receive taps.
    Box(modifier.clipToBounds()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val remaining = 1f - progress.value
            alpha = 1f - .42f * remaining
            translationX = offset * 24.dp.toPx() * remaining
        }) { content() }
    }
}
