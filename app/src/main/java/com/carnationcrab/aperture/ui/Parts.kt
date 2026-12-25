package com.carnationcrab.aperture.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

/** How far figures are turned, so that they read upright however the phone is held. */
val LocalTurn = compositionLocalOf { 0f }

/** The turn for a phone held at [quarter], going the short way round from where it was. */
@Composable
fun turnFor(quarter: Int): Float {
    var target by remember { mutableFloatStateOf(0f) }
    val wanted = -quarter.toFloat()
    val away = ((wanted - target) % 360 + 540) % 360 - 180
    if (away != 0f) target += away
    return animateFloatAsState(target, label = "turn").value
}

@Composable
fun Modifier.upright() = rotate(LocalTurn.current)

/** [upright], and a little smaller on its side, where a word has only the height of its row. */
@Composable
private fun Modifier.uprightWithin(): Modifier {
    val turn = LocalTurn.current
    return rotate(turn).scale(1 - 0.16f * abs(sin(Math.toRadians(turn.toDouble()))).toFloat())
}

@Composable
fun IconAction(icon: ImageVector, says: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = Body.White, enabled: Boolean = true) {
    Box(modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(icon, says, Modifier.size(24.dp).upright(), if (enabled) tint else Body.Dim)
    }
}

/** A label over its value. Amber once set by hand. */
@Composable
fun RowScope.Cell(
    label: String, value: String, hand: Boolean = false, selected: Boolean = false, enabled: Boolean = true, small: Boolean = true,
    spoken: String = "$label, $value", weight: Float = 1f, onClick: () -> Unit,
) {
    Column(
        Modifier.weight(weight).fillMaxHeight().clickable(enabled = enabled, onClick = onClick).clearAndSetSemantics {
            contentDescription = spoken
            role = Role.Button
            this.selected = selected
            if (enabled) onClick { onClick(); true }
        },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Column(Modifier.uprightWithin(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = if (selected) Body.White else Body.Grey, style = Type.Label, maxLines = 1, softWrap = false)
            Text(value, color = if (!enabled) Body.Dim else if (hand) Body.Hand else Body.White, style = if (small) Type.Small else Type.Figure, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.padding(top = 2.dp).size(20.dp, 2.dp).background(if (selected) Body.White else Color.Transparent))
    }
}

/** One of several, all in view. */
@Composable
fun <T> Choice(options: List<T>, chosen: T, label: (T) -> String, modifier: Modifier = Modifier, spoken: (T) -> String = label, onChoose: (T) -> Unit) {
    Row(modifier.fillMaxWidth().height(44.dp), Arrangement.Center, Alignment.CenterVertically) {
        for (o in options) {
            val on = o == chosen
            Box(
                Modifier.weight(1f, fill = false).padding(horizontal = 2.dp).height(36.dp).background(if (on) Body.Line else Color.Transparent, RoundedCornerShape(3.dp))
                    .clickable(role = Role.RadioButton) { onChoose(o) }.padding(horizontal = 9.dp).semantics { selected = on; contentDescription = spoken(o) },
                Alignment.Center,
            ) { Text(label(o), Modifier.clearAndSetSemantics { }, if (on) Body.White else Body.Grey, style = Type.Small, maxLines = 1, softWrap = false) }
        }
    }
}

/** A value with a smaller and a larger one beside it. */
@Composable
fun <T> RowScope.Stepper(label: String, options: List<T>, chosen: T, show: (T) -> String, onChoose: (T) -> Unit) {
    val i = options.indexOf(chosen).let { if (it >= 0) it else 0 }
    Row(Modifier.weight(1f).height(48.dp), Arrangement.Center, Alignment.CenterVertically) {
        @Composable
        fun End(sign: String, to: Int, says: String) = Box(
            Modifier.size(40.dp, 48.dp).clickable(enabled = to in options.indices, role = Role.Button) { onChoose(options[to]) }.semantics { contentDescription = says },
            Alignment.Center,
        ) { Text(sign, Modifier.clearAndSetSemantics { }, if (to in options.indices) Body.White else Body.Line, style = Type.Title) }
        End("\u2212", i - 1, "Less $label")
        Column(Modifier.semantics(mergeDescendants = true) { }.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Body.Grey, style = Type.Label, maxLines = 1)
            Text(show(chosen), color = Body.White, style = Type.Small, maxLines = 1, softWrap = false)
        }
        End("+", i + 1, "More $label")
    }
}

@Composable
fun Action(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, quiet: Boolean = false) {
    Box(
        modifier.height(48.dp).background(if (quiet) Color.Transparent else Body.White, RoundedCornerShape(4.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        Alignment.Center,
    ) { Text(text, color = if (quiet) Body.White else Body.Black, style = Type.Small) }
}
