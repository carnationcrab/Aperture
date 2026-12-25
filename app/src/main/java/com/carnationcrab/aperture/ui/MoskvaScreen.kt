package com.carnationcrab.aperture.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Focus
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Moskva
import com.carnationcrab.aperture.core.Negative
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.MoskvaSettings
import kotlin.math.cos
import kotlin.math.sin

/** Nickel, black enamel and the ruby glass over the frame numbers. */
private object Nickel {
    val Light = Color(0xFFD9D5CB)
    val Mid = Color(0xFF9C978C)
    val Dark = Color(0xFF4A4741)
    val Ruby = Color(0xFF7A0F10)
}

/**
 * The Moskva-5 in the hand. The finder is plain glass: it shows neither focus nor exposure. Everything known about the
 * picture to come stands on the rings.
 */
@Composable
fun MoskvaScreen(f: Finder, on: FinderActions, loading: Boolean = false, ranging: Boolean = false, thumb: @Composable (Modifier) -> Unit, preview: @Composable (Modifier) -> Unit) {
    var open by remember { mutableStateOf(loading) }
    var range by remember { mutableStateOf(ranging) }
    val m = f.settings.moskva
    val quarter by remember(f.held) { derivedStateOf { f.held().quarter } }
    val act by rememberUpdatedState(on)
    DisposableEffect(range) {
        act.ranging(range)
        onDispose { act.ranging(false) }
    }
    fun set(change: (MoskvaSettings) -> MoskvaSettings) = on.setting { it.copy(moskva = change(it.moskva)) }

    CompositionLocalProvider(LocalTurn provides turnFor(quarter)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Body.Black).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                // As it is stamped in the leather, in letters the app's own typeface does not have.
                Text("\u041C\u043E\u0441\u043A\u0432\u0430-5", Modifier.semantics { contentDescription = "Moskva-5" }, Nickel.Light, style = Type.Title.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp))
                Row(Modifier.weight(1f).height(52.dp).padding(start = 8.dp)) {
                    Cell("Film", m.film.label.removeSuffix(" colour"), selected = open, enabled = !f.busy, spoken = "Film, ${m.film.label}, ${m.negative.label}", weight = 1.2f) { open = !open }
                    Cell("Eyepiece", if (range) "Range" else "View", selected = range, spoken = if (range) "Rangefinder. Change to the viewfinder" else "Viewfinder. Change to the rangefinder") { range = !range }
                }
                RedWindow(m, Modifier.upright())
                IconAction(Icons.Settings, "Settings", on::settings, enabled = !f.busy)
            }
            val room = (maxHeight - 52.dp - 356.dp).coerceAtLeast(200.dp)
            val width = minOf(maxWidth, room * 0.75f)
            Box(Modifier.align(Alignment.TopCenter).padding(top = 52.dp).width(width).aspectRatio(0.75f)) {
                preview(Modifier.fillMaxSize())
                if (!range) Finder(m.negative)
                Curtain(f, on)
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Notices(f, on)
                Column(Modifier.fillMaxWidth().background(Body.Black)) {
                    if (open) Roll(m, f.busy, ::set) { open = false }
                    else {
                        if (m.meter) LightMeter(f, m)
                        Ring("Iris", "f/${Stops.plain(m.fNumber, 1)}") { mod ->
                            Dial(
                                "Aperture", Moskva.stops.size, m.stop, { i -> set { it.copy(stop = i) } }, { i -> if (i % 2 == 0) Stops.plain(Moskva.stops[i], 1) else null },
                                { "f/${Stops.plain(Moskva.stops[it], 1)}" }, mod, dot = Moskva.DOT_STOP,
                            )
                        }
                        Ring("Shutter", m.seconds?.let { if (it >= 1) "1 s" else "1/${Moskva.speeds[m.speed]}" } ?: "B") { mod ->
                            Dial(
                                "Shutter speed", Moskva.speeds.size, m.speed, { i -> set { it.copy(speed = i) } }, { i -> Moskva.speeds[i]?.toString() ?: "B" },
                                { i -> Moskva.speeds[i]?.let { if (it == 1) "1 second" else "1/$it" } ?: "B, as long as the button is held" }, mod, gap = 40.dp,
                            )
                        }
                        val engraved = remember { Moskva.distances.associateBy(Moskva::step) }
                        Ring("Metres", metres(m)) { mod ->
                            Dial(
                                "Distance", Moskva.DISTANCE_STEPS, m.distance, { i -> set { it.copy(distance = i) } },
                                { i -> engraved[i]?.let { if (it.isInfinite()) Focus.INFINITY else Stops.plain(it, 1) } }, { Focus.metres(Moskva.metres(it)) }, mod, dot = Moskva.DOT_DISTANCE,
                            )
                        }
                        val (near, far) = Moskva.glass(m.fNumber, m.negative).depth(m.dioptres.toFloat())
                        Text("Sharp from ${Focus.metres(near)} to ${Focus.metres(far)}", Modifier.fillMaxWidth().height(22.dp), Body.Grey, style = Type.Small, textAlign = TextAlign.Center)
                    }
                    ModeRow(f, on)
                    Row(Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        if (f.latest != null) Box(Modifier.size(52.dp).clip(RoundedCornerShape(3.dp)).clickable(role = Role.Button, onClick = on::review).semantics { contentDescription = "Last picture" }) { thumb(Modifier.fillMaxSize().upright()) }
                        else Box(Modifier.size(52.dp), Alignment.Center) { IconAction(Icons.Frames, "Pictures", on::review, tint = Body.Grey) }
                        Knob(m, f.busy) { if (m.finished) open = true else set { it.wind() } }
                        ReleaseButton(f, m, on)
                        Lever(m, f.busy) { set { it.cock() } }
                    }
                }
            }
        }
    }
}

private fun metres(m: MoskvaSettings) = Focus.metres(Moskva.metres(m.distance))

@Composable
private fun Ring(label: String, value: String, dial: @Composable (Modifier) -> Unit) = Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.width(76.dp).upright(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Body.Grey, style = Type.Label)
        Text(value, color = Body.Hand, style = Type.Figure, maxLines = 1, softWrap = false)
    }
    dial(Modifier.weight(1f))
}

/** The bright frame, its edge as unsharp as a mask that close to the eye is. */
@Composable
private fun Finder(negative: Negative) = Canvas(Modifier.fillMaxSize()) {
    val crop = negative.aspect.crop(size.width.toInt(), size.height.toInt()).map { it.toFloat() }
    val (l, t, w, h) = crop
    val soft = (if (negative == Negative.SIX_SIX) 16 else 9).dp.toPx()
    fun edge(from: Offset, to: Offset, at: Offset, area: Size) = drawRect(Brush.linearGradient(listOf(Color.Black, Color.Transparent), from, to), at, area)
    drawRect(Color.Black, Offset.Zero, Size(l, size.height))
    drawRect(Color.Black, Offset(l + w, 0f), Size(size.width - l - w, size.height))
    drawRect(Color.Black, Offset(0f, 0f), Size(size.width, t))
    drawRect(Color.Black, Offset(0f, t + h), Size(size.width, size.height - t - h))
    edge(Offset(l, 0f), Offset(l + soft, 0f), Offset(l, 0f), Size(soft, size.height))
    edge(Offset(l + w, 0f), Offset(l + w - soft, 0f), Offset(l + w - soft, 0f), Size(soft, size.height))
    edge(Offset(0f, t), Offset(0f, t + soft), Offset(0f, t), Size(size.width, soft))
    edge(Offset(0f, t + h), Offset(0f, t + h - soft), Offset(0f, t + h - soft), Size(size.width, soft))
}

/** The number on the film's backing paper, read through ruby glass. */
@Composable
private fun RedWindow(m: MoskvaSettings, modifier: Modifier) {
    val says = if (m.frame == 0) "No frame wound on yet" else "Frame ${m.frame} of ${m.negative.frames}${if (m.wound) "" else ", used"}"
    Box(modifier.size(34.dp).background(Brush.radialGradient(listOf(Color(0xFFA81A18), Nickel.Ruby, Color(0xFF3A0607))), CircleShape).border(1.5.dp, Nickel.Mid, CircleShape).clearAndSetSemantics { contentDescription = says }, Alignment.Center) {
        Text(if (m.frame == 0) "\u2022" else "${m.frame}", color = if (m.wound) Color(0xFFFFD9CF) else Color(0x99FFD9CF), style = Type.Title)
    }
}

/** What a meter in the other hand would say for the film in the camera. */
@Composable
private fun LightMeter(f: Finder, m: MoskvaSettings) {
    val t = f.telemetry()
    val aperture = f.lens?.aperture
    val light = if (t.shutterNs != null && t.iso != null && aperture != null) Metering.lightValue(Metering.Exposure(t.shutterNs, t.iso), aperture) else null
    val text = when {
        light == null -> "Meter"
        else -> {
            val advice = Moskva.advise(light, m.fNumber, m.film.iso)
            val off = m.seconds?.let { Moskva.error(light, m.fNumber, it, m.film.iso) }
            val speed = when (advice) { null -> "B"; 1 -> "1 s"; else -> "1/$advice" }
            "Meter: $speed at f/${Stops.plain(m.fNumber, 1)}" + when { off == null -> ""; off > 0.6 -> ".  Set: ${Stops.formatEv(off)} over"; off < -0.6 -> ".  Set: ${Stops.formatEv(-off).removePrefix("+")} under"; else -> ".  Set right" }
        }
    }
    Text(text, Modifier.fillMaxWidth().height(24.dp), Body.White, style = Type.Small, textAlign = TextAlign.Center)
}

/** The film back: what goes in, and what the camera does not do by itself. */
@Composable
private fun Roll(m: MoskvaSettings, busy: Boolean, set: ((MoskvaSettings) -> MoskvaSettings) -> Unit, close: () -> Unit) {
    var film by remember { mutableStateOf(m.film) }
    var negative by remember { mutableStateOf(m.negative) }
    fun onOff(v: Boolean) = if (v) "On" else "Off"
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Choice(Emulsion.entries, film, { it.label.removePrefix("Foto-").removeSuffix(" colour") }, spoken = Emulsion::label) { film = it }
        Text(
            if (film.colour) "Colour film, ${film.gost} GOST, about ISO ${film.iso}" else "Black and white, ${film.gost} GOST, about ISO ${film.iso}. " + when (film) { Emulsion.FOTO_32 -> "Fine and crisp."; Emulsion.FOTO_250 -> "For poor light; coarse."; else -> "" },
            Modifier.padding(horizontal = 20.dp), Body.Grey, style = Type.Small, textAlign = TextAlign.Center,
        )
        Choice(Negative.entries, negative, { "${it.label}, ${it.frames} frames" }) { negative = it }
        val used = m.frame > (if (m.wound) 1 else 0)
        Action(if (used && !m.finished) "Take out this roll and load a new one" else "Load this roll", { if (!busy) { set { it.load(film, negative) }; close() } }, Modifier.padding(vertical = 4.dp))
        Row(Modifier.fillMaxWidth().height(50.dp)) {
            Cell("Light meter", onOff(m.meter)) { set { it.copy(meter = !it.meter) } }
            Cell("Self-timer", if (m.timer) "10 s" else "Off") { set { it.copy(timer = !it.timer) } }
            Cell("Winds by itself", onOff(m.ready), spoken = "Winds and cocks by itself, ${onOff(m.ready)}") { set { s -> s.copy(ready = !s.ready).let { if (it.ready) it.wind().cock() else it } } }
        }
    }
}

/** The winding knob. It turns until fresh film lies behind the lens, and then no further. */
@Composable
private fun Knob(m: MoskvaSettings, busy: Boolean, onWind: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val turned by animateFloatAsState(m.frame * 200f, androidx.compose.animation.core.tween(500), label = "knob")
    val can = !m.wound && !busy
    Control(if (m.finished) "Roll finished" else if (m.wound) "Wound" else "Wind", if (m.finished) "Roll finished. Load another" else if (m.wound) "Film is wound on" else "Wind the film on", can, { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate); onWind() }) {
        Canvas(Modifier.size(46.dp)) {
            val r = size.minDimension / 2
            rotate(turned) {
                for (i in 0 until 36) {
                    val a = i * Math.PI / 18
                    val way = Offset(cos(a).toFloat(), sin(a).toFloat())
                    drawLine(Nickel.Dark, center + way * r * 0.84f, center + way * r, 2.dp.toPx())
                }
                drawCircle(Brush.linearGradient(if (can) listOf(Nickel.Light, Nickel.Mid) else listOf(Nickel.Mid, Nickel.Dark)), r * 0.86f)
                drawCircle(Nickel.Dark, r * 0.6f, style = Stroke(1.dp.toPx()))
                drawLine(Nickel.Dark, center - Offset(0f, r * 0.45f), center - Offset(0f, r * 0.12f), 2.dp.toPx())
                drawLine(Nickel.Dark, center - Offset(0f, r * 0.45f), center - Offset(r * 0.14f, r * 0.28f), 2.dp.toPx())
                drawLine(Nickel.Dark, center - Offset(0f, r * 0.45f), center - Offset(-r * 0.14f, r * 0.28f), 2.dp.toPx())
            }
        }
    }
}

/** The cocking lever on the rim of the shutter. */
@Composable
private fun Lever(m: MoskvaSettings, busy: Boolean, onCock: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val swung by animateFloatAsState(if (m.cocked) 62f else 0f, label = "lever")
    val can = !m.cocked && !busy
    Control(if (m.cocked) "Cocked" else "Cock", if (m.cocked) "Shutter is cocked" else "Cock the shutter", can, { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onCock() }) {
        Canvas(Modifier.size(46.dp)) {
            val r = size.minDimension / 2
            drawCircle(Nickel.Dark, r * 0.72f, style = Stroke(3.dp.toPx()))
            rotate(-31f + swung) {
                drawLine(if (can) Nickel.Light else Nickel.Mid, center - Offset(0f, r * 0.55f), center - Offset(0f, r * 0.98f), 5.dp.toPx())
                drawCircle(if (can) Nickel.Light else Nickel.Mid, 4.dp.toPx(), center - Offset(0f, r * 0.92f))
            }
        }
    }
}

@Composable
private fun Control(label: String, spoken: String, can: Boolean, onClick: () -> Unit, drawing: @Composable () -> Unit) = Column(
    Modifier.width(76.dp).clickable(enabled = can, role = Role.Button, onClick = onClick).clearAndSetSemantics {
        contentDescription = spoken
        role = Role.Button
        if (can) onClick { onClick(); true } else disabled()
    },
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    drawing()
    Text(label, Modifier.padding(top = 3.dp), if (can) Body.White else Body.Grey, style = Type.Label, maxLines = 1)
}

/** Pressed, not touched: the shutter runs on the way down, and on B stays open until the way up. */
@Composable
private fun ReleaseButton(f: Finder, m: MoskvaSettings, on: FinderActions) {
    val haptics = LocalHapticFeedback.current
    val act by rememberUpdatedState(on)
    var down by remember { mutableStateOf(false) }
    val size by animateFloatAsState(if (down) 0.86f else 1f, label = "release")
    val armed = m.wound && m.cocked && f.live != null
    val r = f.release
    Box(
        Modifier.size(76.dp).semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = "Release the shutter"
            onClick { act.press(); act.lift(); true }
        }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                down = true
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                act.press()
                try { waitForUpOrCancellation() } finally { down = false; act.lift() }
            }
        },
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(if (armed) Nickel.Light else Nickel.Dark, this.size.minDimension / 2 - 2.dp.toPx(), style = Stroke(3.dp.toPx()))
            if (r is Release.Gathering && r.share > 0) drawArc(Body.Hand, -90f, 360 * r.share, false, Offset(2.dp.toPx(), 2.dp.toPx()), Size(this.size.width - 4.dp.toPx(), this.size.height - 4.dp.toPx()), style = Stroke(4.dp.toPx()))
        }
        Box(Modifier.size(58.dp).scale(size).background(Brush.linearGradient(if (armed) listOf(Nickel.Light, Nickel.Mid) else listOf(Nickel.Mid, Nickel.Dark)), CircleShape))
        if (r is Release.Gathering) Text("Open", Modifier.upright(), Body.Black, style = Type.Small) else Spacer(Modifier)
    }
}
