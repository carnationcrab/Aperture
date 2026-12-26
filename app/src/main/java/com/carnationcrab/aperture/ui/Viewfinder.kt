package com.carnationcrab.aperture.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.carnationcrab.aperture.camera.CameraEngine
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Flash
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Status
import com.carnationcrab.aperture.core.Durations
import com.carnationcrab.aperture.core.Focus
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.Drive
import kotlin.math.abs

private val TOP = 52.dp

/** The whole screen of the camera. [preview] draws the camera's picture; everything else is here. */
@Composable
fun Viewfinder(f: Finder, on: FinderActions, initial: Tray? = null, thumb: @Composable (Modifier) -> Unit = {}, preview: @Composable (Modifier) -> Unit) {
    var tray by remember { mutableStateOf(initial) }
    LaunchedEffect(f.mode) { if (tray?.fits(f) == false) tray = null }
    val quarter by remember(f.held) { derivedStateOf { f.held().quarter } }
    val wide = f.mode.films
    val shape = if (wide) 9f / 16 else 3f / 4

    CompositionLocalProvider(LocalTurn provides turnFor(quarter)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Body.Black).statusBarsPadding().navigationBarsPadding()) {
            // Film fills the screen behind the controls; a photo keeps clear of them where there is room.
            val room = if (wide) maxHeight - TOP else (maxHeight - TOP - 262.dp).coerceAtLeast(200.dp)
            val width = minOf(maxWidth, room * shape)
            Box(Modifier.align(Alignment.TopCenter).padding(top = TOP).width(width).aspectRatio(shape)) {
                preview(Modifier.fillMaxSize())
                Overlays(f, on)
                Curtain(f, on)
            }
            TopBar(f, on, tray, Modifier.align(Alignment.TopCenter)) { tray = if (tray == it) null else it }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Notices(f, on)
                Column(Modifier.fillMaxWidth().background(if (wide) Color.Black.copy(alpha = 0.74f) else Body.Black).animateContentSize()) {
                    if (f.mode != Mode.SCAN) {
                        Scale(f, Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 40.dp))
                        Readouts(f, tray) { tray = if (tray == it) null else it }
                    }
                    val open = tray
                    if (open == null || f.lens == null) { if (f.moskva) MoskvaRow(f, on) else LensRow(f, on) } else OpenTray(open, f, on) { tray = it }
                    ModeRow(f, on)
                    Row(Modifier.fillMaxWidth().height(96.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f), Alignment.Center) {
                            if (f.release is Release.Filming) { if (f.mode == Mode.VIDEO) IconAction(if (f.release.paused) Icons.Play else Icons.Pause, if (f.release.paused) "Go on filming" else "Pause", on::pause) }
                            else if (f.latest != null) Box(Modifier.size(52.dp).clip(RoundedCornerShape(3.dp)).clickable(role = Role.Button, onClickLabel = "Look at pictures", onClick = on::review).semantics { contentDescription = "Last picture" }) { thumb(Modifier.fillMaxSize().upright()) }
                            else IconAction(Icons.Frames, "Pictures", on::review, tint = Body.Grey)
                        }
                        ShutterButton(f, on)
                        Box(Modifier.weight(1f), Alignment.Center) {
                            if (f.release is Release.Filming) { if (f.mode == Mode.VIDEO) IconAction(Icons.Still, "Take a photo", on::still) }
                            else if (f.mode != Mode.SCAN) IconAction(Icons.Tools, if (tray == Tray.TOOLS) "Hide tools" else "Tools", { tray = if (tray == Tray.TOOLS) null else Tray.TOOLS }, Modifier.background(if (tray == Tray.TOOLS) Body.Line else Color.Transparent, RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
        }
    }
}

private fun Tray.fits(f: Finder) = when (this) {
    Tray.SHUTTER, Tray.ISO -> f.byHand
    Tray.DRIVE -> f.mode == Mode.PHOTO || f.mode == Mode.NIGHT || f.moskva
    Tray.IRIS, Tray.TIME, Tray.ROLL -> f.moskva
    Tray.FORMAT -> f.mode == Mode.PHOTO
    Tray.FILM -> f.mode.films
    Tray.SOUND -> f.mode == Mode.VIDEO
    Tray.PHONE -> f.mode == Mode.NIGHT
    Tray.LOOK -> f.mode != Mode.NIGHT && f.mode != Mode.SCAN && !f.moskva
    Tray.METER, Tray.AUTOFOCUS, Tray.WHITE, Tray.FOCUS -> f.mode != Mode.NIGHT && f.mode != Mode.SCAN
    Tray.EV, Tray.TOOLS -> f.mode != Mode.SCAN
    Tray.FLASH -> !f.moskva
}

@Composable
private fun TopBar(f: Finder, on: FinderActions, open: Tray?, modifier: Modifier, choose: (Tray) -> Unit) {
    val s = f.settings
    val c = f.controls
    Row(modifier.fillMaxWidth().height(TOP).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (f.byHand) {
            // As on a mode dial: P gives everything back, M takes over what the camera has chosen.
            val hand = !c.autoExposure
            Box(
                Modifier.size(44.dp, 48.dp).clickable(role = Role.Button) {
                    val t = f.telemetry()
                    on.controls { if (it.autoExposure) it.copy(shutterNs = t.shutterNs, iso = t.iso) else it.copy(shutterNs = null, iso = null) }
                }.semantics { contentDescription = if (hand) "Exposure by hand, ${f.program}. Return to automatic" else "Automatic exposure. Take over by hand" },
                Alignment.Center,
            ) {
                Box(Modifier.upright().border(1.5.dp, if (hand) Body.Hand else Body.White, RoundedCornerShape(3.dp)).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Text(f.program, color = if (hand) Body.Hand else Body.White, style = Type.Title)
                }
            }
        }
        @Composable
        fun item(tray: Tray, label: String, value: String, hand: Boolean = false, enabled: Boolean = true, weight: Float = 1f) =
            Cell(label, value, hand, open == tray, enabled && !(f.release is Release.Filming && tray != Tray.FLASH && tray != Tray.METER && tray != Tray.AUTOFOCUS), weight = weight) { choose(tray) }

        val flash = f.lens?.hasFlash == true
        if (!f.moskva) item(Tray.FLASH, if (f.mode.films || f.mode == Mode.SCAN) "Light" else "Flash", if (flash) (if (f.mode.films && c.flash != Flash.TORCH) "Off" else c.flash.label) else "None", c.flash != Flash.OFF, flash)
        when (f.mode) {
            Mode.PHOTO -> {
                val d = s.drive
                item(Tray.DRIVE, "Drive", if (d.drive == Drive.SINGLE && d.timer > 0) "${d.timer} s" else d.drive.label, d.drive != Drive.SINGLE || d.timer > 0)
                item(Tray.FORMAT, "Format", (f.live?.format ?: s.format).label, weight = 1.25f)
            }
            Mode.VIDEO -> {
                val film = f.film
                item(Tray.FILM, "Film", "${film.size.label} ${film.fps}${if (f.live?.hdr == true) " HDR" else ""}", weight = 1.3f)
                item(Tray.SOUND, "Sound", if (!film.sound) "Off" else if (film.gain == 0) "On" else "${if (film.gain > 0) "+" else "\u2212"}${abs(film.gain)} dB", film.gain != 0)
            }
            Mode.SLOW -> item(Tray.FILM, "Film", "${f.film.size.label} ${f.film.slowFps}")
            Mode.LAPSE -> item(Tray.FILM, "Film", "${f.film.size.label}, ${Stops.plain(s.film.lapseMs / 1000.0, 1)} s", weight = 1.3f)
            Mode.NIGHT -> {
                item(Tray.PHONE, "Mode", CameraEngine.extensionName(s.phoneMode ?: f.phoneModes.firstOrNull() ?: -1) ?: "None", enabled = f.phoneModes.isNotEmpty())
                item(Tray.DRIVE, "Timer", if (s.drive.timer > 0) "${s.drive.timer} s" else "Off", s.drive.timer > 0)
            }
            Mode.MOSKVA -> {
                item(Tray.ROLL, "Film", "${s.moskva.film.label.removeSuffix(" colour")} ${s.moskva.negative.label}", weight = 1.6f)
                item(Tray.DRIVE, "Timer", if (s.drive.timer > 0) "${s.drive.timer} s" else "Off", s.drive.timer > 0)
            }
            Mode.SCAN -> Unit
        }
        if (f.mode != Mode.NIGHT && f.mode != Mode.SCAN) {
            if (f.mode != Mode.SLOW) item(Tray.METER, "Meter", s.pattern.label)
            item(Tray.AUTOFOCUS, "Focus", if (c.focus != null) "MF" else s.focusing.label, c.focus != null)
        }
        if (f.moskva && (s.moskva.iris != null || s.moskva.time != null) || c.lasting().copy(flash = Flash.OFF, zoom = 1f) != Controls() || c.exposureLocked || c.whiteLocked) IconAction(Icons.Reset, "Everything automatic", {
            on.controls { Controls(flash = it.flash, zoom = it.zoom) }
            if (f.moskva) on.setting { it.copy(moskva = it.moskva.copy(iris = null, time = null)) }
        }, Modifier.width(40.dp), enabled = f.release !is Release.Exposing)
        IconAction(Icons.Settings, "Settings", on::settings, enabled = !f.busy)
    }
}

/** The light meter's scale. In automatic it shows the compensation; by hand, how far off a middle exposure is. */
@Composable
private fun Scale(f: Finder, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = "Exposure scale" }) {
        val t = f.telemetry()
        val value = if (f.moskva && f.settings.moskva.byHand) f.moskvaExposure()?.error ?: 0.0 else if (f.ownExposure && !f.moskva) t.meter ?: 0.0 else f.controls.ev
        val middle = size.width / 2
        val step = size.width / 18
        for (i in -9..9) {
            val full = i % 3 == 0
            val x = middle + i * step
            if (full && i != 0) {
                val laid = measurer.measure("${abs(i / 3)}", Type.Label.copy(color = Body.Grey))
                drawText(laid, topLeft = Offset(x - laid.size.width / 2f, -1.dp.toPx()))
            } else drawLine(if (i == 0) Body.White else Body.Dim, Offset(x, (if (i == 0) 3 else 6).dp.toPx()), Offset(x, 11.dp.toPx()), 1.5.dp.toPx())
        }
        val at = (value * 3).toFloat().coerceIn(-9.6f, 9.6f)
        val x = middle + at * step
        val ink = if (abs(value) < 0.17) Body.White else Body.Hand
        drawLine(ink, Offset(x, 13.dp.toPx()), Offset(x, 20.dp.toPx()), 3.dp.toPx(), StrokeCap.Butt)
        // Off the end of the scale.
        if (abs(value * 3) > 9.6) drawLine(ink, Offset(x + (if (value > 0) 5 else -5).dp.toPx(), 16.5.dp.toPx()), Offset(x + (if (value > 0) 10 else -10).dp.toPx(), 16.5.dp.toPx()), 2.dp.toPx())
        // Where compensation asks the needle to stand.
        if (f.ownExposure && !f.controls.manualExposure && f.controls.ev != 0.0) drawCircle(Body.Hand, 1.5.dp.toPx(), Offset(middle + (f.controls.ev * 3).toFloat() * step, 12.dp.toPx()))
    }
}

@Composable
private fun Readouts(f: Finder, open: Tray?, choose: (Tray) -> Unit) {
    val t = f.telemetry()
    val c = f.controls
    val l = f.lens
    val none = "\u2013"
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp)) {
        @Composable
        fun cell(tray: Tray, label: String, value: String, hand: Boolean, enabled: Boolean, spoken: String) =
            Cell(label, value, hand, open == tray, enabled, small = false, spoken = "$spoken, $value${if (hand) "" else ", automatic"}") { choose(tray) }

        if (f.moskva) {
            val m = f.settings.moskva
            val set = f.moskvaExposure()
            // Left to itself the shutter is never open longer than a hand can hold.
            val seconds = m.time ?: set?.seconds?.let { minOf(it, (t.shutterNs ?: Long.MAX_VALUE).toDouble() / Stops.SECOND) }
            cell(Tray.TIME, "Shutter", seconds?.let { Stops.formatShutter((it * Stops.SECOND).toLong()) } ?: none, m.time != null, true, "Shutter speed")
            cell(Tray.IRIS, "Aperture", set?.let { "f/${Stops.plain(it.stop, 1)}" } ?: none, m.iris != null, true, "Aperture")
            if (m.byHand) set?.let { Stops.formatEv(it.error.coerceIn(-9.0, 9.0)) }.let { Cell("Meter", it ?: none, small = false, spoken = "Light meter, ${it ?: none}") { choose(Tray.TIME) } }
            else cell(Tray.EV, "EV", Stops.formatEv(c.ev), c.ev != 0.0, true, "Exposure compensation")
        } else {
        cell(Tray.SHUTTER, "Shutter", (f.shutterNs.takeIf { f.byHand } ?: t.shutterNs)?.let(f::shutter) ?: none, c.shutterNs != null && f.byHand, f.byHand, "Shutter speed")
        cell(Tray.ISO, "ISO", (c.iso.takeIf { f.byHand } ?: t.iso)?.toString() ?: none, c.iso != null && f.byHand, f.byHand, "ISO")
        // With both held there is nothing left to compensate, and the reading becomes the light meter.
        if (c.manualExposure && f.byHand) cell(Tray.EV, "Meter", t.meter?.let { Stops.formatEv(it.coerceIn(-9.0, 9.0)) } ?: none, false, true, "Light meter")
        else cell(Tray.EV, "EV", Stops.formatEv(c.ev), c.ev != 0.0, true, "Exposure compensation")
        }
        val canFocus = (l?.closestFocus ?: 0f) > 0 && f.mode != Mode.NIGHT
        cell(Tray.FOCUS, "Focus", if (l != null && l.closestFocus <= 0) "Fixed" else (c.focus ?: t.focus)?.let(Focus::format) ?: "Auto", c.focus != null, canFocus, "Focus distance")
        cell(Tray.WHITE, "WB", (c.kelvin ?: t.kelvin)?.let { "$it" + if (it < 10_000) " K" else "" } ?: "Auto", c.kelvin != null || c.whiteLocked, l?.colour != null && f.mode != Mode.NIGHT, "White balance")
    }
}

@Composable
internal fun ModeRow(f: Finder, on: FinderActions) {
    val offered = Mode.entries.filter {
        when (it) {
            Mode.NIGHT -> f.phoneModes.isNotEmpty() || f.mode == Mode.NIGHT
            Mode.MOSKVA -> f.canBeMoskva || f.mode == Mode.MOSKVA
            Mode.SLOW -> f.lens?.slow?.isNotEmpty() == true || f.mode == Mode.SLOW
            else -> true
        }
    }
    Row(Modifier.fillMaxWidth().height(40.dp), Arrangement.Center, Alignment.CenterVertically) {
        for (m in offered) {
            val chosen = m == f.mode
            Box(
                Modifier.height(40.dp).clickable(enabled = !f.busy, role = Role.Tab) { on.mode(m) }.padding(horizontal = 8.dp).semantics { selected = chosen },
                Alignment.Center,
            ) { Text(m.label, color = if (chosen) Body.White else if (f.busy) Body.Line else Body.Grey, style = if (chosen) Type.Title.copy(fontSize = Type.Small.fontSize * 1.1f) else Type.Small, maxLines = 1) }
        }
    }
}

@Composable
internal fun Notices(f: Finder, on: FinderActions) {
    if (f.code != null && f.mode == Mode.SCAN) CodeCard(f.code, on::forgetCode)
    val text = f.notice ?: return
    LaunchedEffect(text) {
        kotlinx.coroutines.delay(5000)
        on.dismiss()
    }
    Text(
        text, Modifier.padding(12.dp).fillMaxWidth().background(Body.Panel.copy(alpha = 0.92f), RoundedCornerShape(4.dp)).clickable(onClickLabel = "Dismiss", onClick = on::dismiss).padding(horizontal = 16.dp, vertical = 12.dp),
        Body.White, style = Type.Body, textAlign = TextAlign.Center,
    )
}

/** What covers the picture: the countdown, the shutter itself, and a camera that will not start. */
@Composable
internal fun Curtain(f: Finder, on: FinderActions) {
    when (val r = f.release) {
        is Release.Counting -> Box(Modifier.fillMaxSize(), Alignment.Center) { Text("${r.left}", Modifier.upright(), Body.White, style = Type.Count) }
        is Release.Exposing -> {
            val says = r.says ?: r.shutterNs?.takeIf { it > Stops.SECOND / 4 }?.let { "Hold still, ${Stops.formatShutter(it)}" }
            if (says != null) Box(Modifier.fillMaxSize().background(Body.Black.copy(alpha = 0.85f)), Alignment.Center) { Text(says, Modifier.upright(), Body.White, style = Type.Title) }
            else {
                // A blink, as a shutter is.
                val dark = remember { Animatable(1f) }
                LaunchedEffect(Unit) { dark.animateTo(0f, tween(180, delayMillis = 40)) }
                Canvas(Modifier.fillMaxSize()) { drawRect(Body.Black, alpha = dark.value) }
            }
        }
        else -> if (f.status is Status.Failed) Column(
            Modifier.fillMaxSize().background(Body.Black).padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Text(
                when (f.status.reason) {
                    Status.Reason.IN_USE -> "Another app is using the camera."
                    Status.Reason.DISABLED -> "The camera is switched off for this phone. Turn on Camera access in Quick Settings."
                    Status.Reason.BROKEN -> "The camera stopped answering."
                    Status.Reason.UNSUPPORTED -> "This lens cannot do that at this size. Choose another lens or another size."
                },
                color = Body.White, style = Type.Body, textAlign = TextAlign.Center,
            )
            Action("Try again", on::retry)
        }
    }
}

/** White for a photo, red for film. Amber round it shows how far a series has come. */
@Composable
private fun ShutterButton(f: Finder, on: FinderActions) {
    val haptics = LocalHapticFeedback.current
    var down by remember { mutableStateOf(false) }
    val r = f.release
    val ready = f.live != null && f.mode != Mode.SCAN
    val enabled = ready && r !is Release.Exposing
    val going = r is Release.Filming || r is Release.Series || r is Release.Gathering || r is Release.Counting
    val size by animateFloatAsState(if (going) 0.45f else if (down) 0.88f else 1f, label = "shutter")
    val corner by animateFloatAsState(if (going) 6f else 34f, label = "corner")
    val ink = if (f.mode.films) Body.Record else Body.White
    val act by rememberUpdatedState(on)
    val burst by rememberUpdatedState(f.settings.drive.drive == Drive.BURST)
    Box(
        Modifier.size(84.dp).semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = if (going) "Stop" else if (f.mode.films) "Film" else "Take a photo"
            if (enabled) onClick { act.press(); act.lift(); true } else disabled()
        }.pointerInput(enabled) {
            if (enabled) awaitEachGesture {
                awaitFirstDown()
                down = true
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                act.press()
                try {
                    // Sliding off does not take the picture, but ends a burst.
                    if (waitForUpOrCancellation() != null || burst) act.lift()
                } finally {
                    down = false
                }
            }
        },
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(3.dp.toPx())
            val inset = 2.dp.toPx()
            val area = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
            drawArc(if (ready) Body.White else Body.Dim, 0f, 360f, false, Offset(inset, inset), area, style = stroke)
            val share = when (r) {
                is Release.Gathering -> r.share
                is Release.Series -> r.total?.let { r.done.toFloat() / it }
                else -> null
            }
            if (share != null) drawArc(Body.Hand, -90f, 360 * share, false, Offset(inset, inset), area, style = Stroke(4.dp.toPx()))
        }
        Box(Modifier.size(68.dp).scale(size).background(if (ready) ink else Body.Dim, RoundedCornerShape(corner.dp)))
        val count = when (r) {
            is Release.Series -> if (r.total != null) "${r.done}/${r.total}" else "${r.done}"
            is Release.Gathering -> "${r.frames}"
            else -> null
        }
        if (count != null) Text(count, Modifier.upright(), Body.Black, style = Type.Label)
    }
}

/** Time filmed, or frames gathered, over the picture. */
@Composable
internal fun Clock(f: Finder, modifier: Modifier) {
    val r = f.release as? Release.Filming ?: return
    Row(modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(9.dp).background(if (r.paused) Body.Grey else Body.Record, CircleShape))
        Text(Durations.clock(f.filmed() / 1_000_000) + (r.frames?.let { "   $it frames" } ?: ""), Modifier.padding(start = 7.dp), Body.White, style = Type.Small)
    }
}
