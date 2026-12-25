package com.carnationcrab.aperture.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A barrel to turn under the thumb: marks slide past a fixed index, and each one clicks. [mark] gives the
 * figure engraved at a step, or null for a plain line. The index is amber when the value is set by [hand].
 */
@Composable
fun Dial(
    name: String,
    steps: Int,
    index: Int,
    onIndex: (Int) -> Unit,
    mark: (Int) -> String?,
    value: (Int) -> String,
    modifier: Modifier = Modifier,
    hand: Boolean = false,
    /** From one step to the next. */
    gap: Dp = 13.dp,
    /** Where a red dot is painted, if anywhere. */
    dot: Int? = null,
    onTurning: (Boolean) -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    val apart = with(LocalDensity.current) { gap.toPx() }
    val report by rememberUpdatedState(onIndex)
    var turning by remember { mutableStateOf(false) }
    var at by remember { mutableFloatStateOf(index.toFloat()) }
    var sent by remember { mutableIntStateOf(index) }
    if (!turning && sent != index) {
        at = index.toFloat()
        sent = index
    }
    // Follows the thumb exactly while turned, and settles on the mark when let go.
    val shown by animateFloatAsState(if (turning) at else index.toFloat(), if (turning) snap() else spring(stiffness = 900f), label = "dial")
    val turn = LocalTurn.current
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val ink = Type.Label.copy(color = Body.Grey)

    val state = rememberDraggableState { delta ->
        at = (at - delta / apart).coerceIn(0f, (steps - 1).coerceAtLeast(0).toFloat())
        val n = at.roundToInt()
        if (n != sent) {
            sent = n
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            report(n)
        }
    }
    Canvas(
        modifier.fillMaxWidth().height(56.dp)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .draggable(
                state, Orientation.Horizontal,
                onDragStarted = { turning = true; onTurning(true) },
                onDragStopped = { turning = false; onTurning(false) },
            )
            .semantics {
                contentDescription = name
                stateDescription = value(index)
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..(steps - 1).coerceAtLeast(1).toFloat(), (steps - 2).coerceAtLeast(0))
                setProgress { report(it.roundToInt().coerceIn(0, steps - 1)); true }
            },
    ) {
        val middle = size.width / 2
        val reach = (middle / apart).toInt() + 2
        for (i in (shown.toInt() - reach).coerceAtLeast(0)..(shown.toInt() + reach).coerceAtMost(steps - 1)) {
            val x = middle + (i - shown) * apart
            val text = mark(i)
            drawLine(if (text != null) Body.White else Body.Dim, Offset(x, 14.dp.toPx()), Offset(x, (if (text != null) 28 else 23).dp.toPx()), 1.dp.toPx())
            if (i == dot) drawCircle(Body.Record, 3.dp.toPx(), Offset(x, 8.dp.toPx()))
            if (text != null) {
                val laid = measurer.measure(text, ink)
                val middleOfText = Offset(x, 33.dp.toPx() + laid.size.height / 2f)
                rotate(turn, middleOfText) { drawText(laid, topLeft = middleOfText - Offset(laid.size.width / 2f, laid.size.height / 2f)) }
            }
        }
        // Fades into the dark at both ends, as a barrel turns away.
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.2f to Color.Black, 0.8f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        drawLine(if (hand) Body.Hand else Body.White, Offset(middle, 0f), Offset(middle, 28.dp.toPx()), 2.dp.toPx())
    }
}
