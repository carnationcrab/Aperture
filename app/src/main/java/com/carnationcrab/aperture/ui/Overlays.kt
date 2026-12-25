package com.carnationcrab.aperture.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.carnationcrab.aperture.camera.Code
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Point
import com.carnationcrab.aperture.camera.Reading
import com.carnationcrab.aperture.camera.Status
import com.carnationcrab.aperture.core.Attitude
import com.carnationcrab.aperture.data.Grid
import com.carnationcrab.aperture.data.Scope
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** Everything drawn on the picture, and what touching it does. */
@Composable
fun BoxScope.Overlays(f: Finder, on: FinderActions) {
    val haptics = LocalHapticFeedback.current
    val s = f.settings
    val c by rememberUpdatedState(f.controls)
    val act by rememberUpdatedState(on)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val enabled = f.status is Status.Live && f.release !is Release.Exposing && f.release !is Release.Gathering
    fun at(o: Offset) = Point((o.x / size.width).coerceIn(0f, 1f), (o.y / size.height).coerceIn(0f, 1f))
    fun near(p: Point?, o: Offset, reach: Float) = p != null && hypot(p.x * size.width - o.x, p.y * size.height - o.y) < reach

    Box(
        Modifier.fillMaxSize().onSizeChanged { size = it }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val reach = 36.dp.toPx()
                awaitEachGesture {
                    // Two fingers zoom. One, started on the focus mark, draws the meter away from it.
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val grips = near(c.point, first.position, reach) || near(c.meterPoint, first.position, reach)
                    var moved = 0f
                    do {
                        val e = awaitPointerEvent()
                        if (e.changes.size > 1) {
                            val z = e.calculateZoom()
                            if (z != 1f) act.zoom(z)
                            e.changes.forEach { it.consume() }
                        } else if (grips) {
                            val change = e.changes.first()
                            moved += change.positionChange().getDistance()
                            if (moved > viewConfiguration.touchSlop) {
                                val to = at(change.position)
                                act.controls { it.copy(meterPoint = to, exposureLocked = false) }
                                change.consume()
                            }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(
                    onTap = { o ->
                        // Touching the mark again lifts it.
                        act.controls { if (near(it.point, o, 30.dp.toPx())) unlocked(it).copy(point = null, meterPoint = null) else unlocked(it).copy(point = at(o), meterPoint = null) }
                    },
                    onLongPress = { o ->
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        act.controls { it.copy(point = at(o), meterPoint = null, exposureLocked = true, focusLocked = true) }
                    },
                )
            }.semantics { contentDescription = "Viewfinder. Touch to focus and meter, hold to lock" },
    ) {
        if (s.aspect.ratio != null && f.mode == Mode.PHOTO) Canvas(Modifier.fillMaxSize()) {
            val (l, t, w, h) = s.aspect.crop(this.size.width.toInt(), this.size.height.toInt()).map { it.toFloat() }
            val veil = Color.Black.copy(alpha = 0.72f)
            drawRect(veil, Offset.Zero, Size(this.size.width, t))
            drawRect(veil, Offset(0f, t + h), Size(this.size.width, this.size.height - t - h))
            drawRect(veil, Offset(0f, t), Size(l, h))
            drawRect(veil, Offset(l + w, t), Size(this.size.width - l - w, h))
        }
        if (f.mode != Mode.SCAN) Grid(s.tools.grid, f)
        if (s.tools.level && f.mode != Mode.SCAN) Level(f)
        if (s.manner.faces && f.controls.point == null) Canvas(Modifier.fillMaxSize()) {
            for (face in f.telemetry().faces) drawRect(
                Body.White.copy(alpha = 0.8f), Offset(face.left * this.size.width, face.top * this.size.height),
                Size((face.right - face.left) * this.size.width, (face.bottom - face.top) * this.size.height), style = Stroke(1.dp.toPx()),
            )
        }
        Marks(f)
        if (f.mode == Mode.SCAN) Canvas(Modifier.fillMaxSize()) {
            val side = this.size.width * 0.62f
            corners(center, side / 2, 26.dp.toPx(), Body.White, 2.dp.toPx())
        }
        if (s.tools.scope != Scope.OFF && f.mode != Mode.SCAN) Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(104.dp).upright()) { Scope(f, Modifier.size(104.dp, 50.dp)) }
        Column(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalAlignment = Alignment.End) {
            Clock(f, Modifier)
            if (f.release is Release.Filming && f.mode == Mode.VIDEO && s.film.sound) LevelBars(f.levels, Modifier.padding(top = 6.dp).size(96.dp, 14.dp))
            if (f.saving > 0) Tag(if (f.saving == 1) "Saving" else "Saving ${f.saving}")
        }
        val held = f.controls
        if (held.exposureLocked || held.focusLocked) Tag(if (held.focusLocked) "Focus and exposure locked" else "Exposure locked", Modifier.align(Alignment.TopCenter).padding(top = 64.dp), true)
        if (f.status is Status.Live && !f.status.direct && s.directLens && f.mode == Mode.PHOTO && f.lens?.physicalId != null) Tag("The phone may swap lenses here", Modifier.align(Alignment.TopCenter).padding(8.dp))
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier = Modifier, hand: Boolean = false) =
    Text(text, modifier.padding(top = 4.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 3.dp), if (hand) Body.Hand else Body.White, style = Type.Label)

private fun DrawScope.corners(at: Offset, r: Float, arm: Float, ink: Color, width: Float) {
    for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
        val corner = at + Offset(sx * r, sy * r)
        // From half a line outside, so that the two arms meet in a corner.
        drawLine(ink, corner + Offset(sx * width / 2, 0f), corner - Offset(sx * arm, 0f), width)
        drawLine(ink, corner, corner - Offset(0f, sy * arm), width)
    }
}

/** The focus mark, and the meter's own once drawn away from it. */
@Composable
private fun Marks(f: Finder) = Canvas(Modifier.fillMaxSize()) {
    f.controls.point?.let { p ->
        val focused = f.telemetry().focused
        val ink = if (f.controls.focusLocked) Body.Hand else if (focused == false) Body.Record else Body.White
        val o = Offset(p.x * size.width, p.y * size.height)
        corners(o, 30.dp.toPx(), 10.dp.toPx(), ink, 1.5.dp.toPx())
        if (focused == true) drawCircle(ink, 2.dp.toPx(), o)
    }
    f.controls.meterPoint?.let { p ->
        val o = Offset(p.x * size.width, p.y * size.height)
        drawCircle(Body.Hand, 17.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
        drawCircle(Body.Hand, 3.dp.toPx(), o)
    }
}

/** Lines within the finished picture, whatever its shape. */
@Composable
private fun Grid(grid: Grid, f: Finder) {
    if (grid == Grid.OFF) return
    Canvas(Modifier.fillMaxSize()) {
        val (l, t, w, h) = if (f.mode == Mode.PHOTO) f.settings.aspect.crop(size.width.toInt(), size.height.toInt()).map { it.toFloat() } else listOf(0f, 0f, size.width, size.height)
        val ink = Color.White.copy(alpha = 0.34f)
        fun across(share: Float) = drawLine(ink, Offset(l, t + h * share), Offset(l + w, t + h * share), 1.dp.toPx() * 0.7f)
        fun down(share: Float) = drawLine(ink, Offset(l + w * share, t), Offset(l + w * share, t + h), 1.dp.toPx() * 0.7f)
        fun slant(from: Offset, to: Offset) = drawLine(ink, from, to, 1.dp.toPx() * 0.7f)
        when (grid) {
            Grid.OFF -> Unit
            Grid.THIRDS -> for (i in 1..2) { across(i / 3f); down(i / 3f) }
            Grid.GOLDEN -> for (v in listOf(0.382f, 0.618f)) { across(v); down(v) }
            Grid.CROSS -> { across(0.5f); down(0.5f) }
            Grid.SQUARE -> for (i in 1..3) { across(i / 4f); down(i / 4f) }
            Grid.DIAGONAL -> {
                slant(Offset(l, t), Offset(l + w, t + h)); slant(Offset(l + w, t), Offset(l, t + h))
                val s = minOf(w, h)
                slant(Offset(l, t), Offset(l + s, t + s)); slant(Offset(l + w, t), Offset(l + w - s, t + s))
                slant(Offset(l, t + h), Offset(l + s, t + h - s)); slant(Offset(l + w, t + h), Offset(l + w - s, t + h - s))
            }
        }
    }
}

/** A horizon that stays level while the marks beside it turn with the phone, and drops or climbs as the lens is tipped. */
@Composable
private fun Level(f: Finder) = Canvas(Modifier.fillMaxSize()) {
    val h = f.held()
    val half = 34.dp.toPx()
    val pale = Color.White.copy(alpha = 0.6f)
    val roll = h.roll
    if (roll == null) {
        // Pointing straight down or up: a cross to bring to the middle, for copying a page or a ceiling.
        if (abs(h.pitch) < 60) return@Canvas
        val off = 90 - abs(h.pitch)
        val ink = if (off <= 1) Body.Hand else pale
        drawLine(ink, center - Offset(half / 2, 0f), center + Offset(half / 2, 0f), 1.5.dp.toPx())
        drawLine(ink, center - Offset(0f, half / 2), center + Offset(0f, half / 2), 1.5.dp.toPx())
        return@Canvas
    }
    val off = Attitude.tilt(roll)
    if (abs(off) > 20) return@Canvas
    val isLevel = abs(off) < 0.6f
    val ink = if (isLevel) Body.Hand else pale
    rotate(-h.quarter.toFloat()) {
        for (side in listOf(-1, 1)) drawLine(ink, center + Offset(side * (half + 6.dp.toPx()), 0f), center + Offset(side * (half + 20.dp.toPx()), 0f), 1.5.dp.toPx())
    }
    rotate(-roll) {
        drawLine(ink, center - Offset(half, 0f), center + Offset(half, 0f), (if (isLevel) 2.5f else 1.5f).dp.toPx())
        // One dot's width to a degree up or down.
        val rise = (h.pitch.coerceIn(-15f, 15f)) * 2.dp.toPx()
        if (abs(h.pitch) in 1f..45f) drawLine(pale, center + Offset(-8.dp.toPx(), rise), center + Offset(8.dp.toPx(), rise), 1.5.dp.toPx())
    }
}

@Composable
private fun Scope(f: Finder, modifier: Modifier) = Canvas(modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 4.dp)) {
    val r = f.reading() ?: return@Canvas
    if (f.settings.tools.scope == Scope.WAVEFORM) waveform(r) else histogram(r)
}

/** Three channels over each other, grey where they agree. Square-rooted, so one flat tone does not hide the rest. */
private fun DrawScope.histogram(r: Reading) {
    val step = size.width / (Reading.BINS - 1)
    for ((channel, ink) in listOf(r.red to Color(0xFFFF5A4D), r.green to Color(0xFF59D66B), r.blue to Color(0xFF5B9BFF))) {
        val path = Path().apply {
            moveTo(0f, size.height)
            channel.forEachIndexed { i, n -> lineTo(i * step, size.height * (1 - sqrt((n.toFloat() / r.peak).coerceAtMost(1f)))) }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, ink.copy(alpha = 0.42f), blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
    }
    // A bar at the end that is clipping.
    val lost = r.red.sum() / 100
    val bar = Size(2.dp.toPx(), size.height)
    if (maxOf(r.red.first(), r.green.first(), r.blue.first()) > lost * 2) drawRect(Body.Hand, Offset(-4.dp.toPx(), 0f), bar)
    if (maxOf(r.red.last(), r.green.last(), r.blue.last()) > lost) drawRect(Body.Hand, Offset(size.width + 2.dp.toPx(), 0f), bar)
}

/** Brightness by place, left to right, black at the bottom and white at the top. */
private fun DrawScope.waveform(r: Reading) {
    val points = ArrayList<Offset>(Reading.WIDTH * Reading.HEIGHT / 2)
    for (x in 0 until Reading.WIDTH) for (y in 0 until Reading.HEIGHT step 2) points += Offset((x + 0.5f) * size.width / Reading.WIDTH, size.height * (1 - r.tone(x, y) / 255f))
    drawPoints(points, PointMode.Points, Body.White.copy(alpha = 0.22f), size.width / Reading.WIDTH)
    for (v in listOf(0f, 0.5f, 1f)) drawLine(Body.Dim, Offset(0f, size.height * v), Offset(size.width, size.height * v), 1f)
}

/** What a code says. Nothing is opened or followed until asked. */
@Composable
fun CodeCard(code: Code, onClose: () -> Unit) {
    val context = LocalContext.current
    var refused by remember(code) { mutableStateOf(false) }
    Column(Modifier.padding(12.dp).fillMaxWidth().background(Body.Panel, RoundedCornerShape(6.dp)).padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 8.dp)) {
        Text(code.kind, color = Body.Grey, style = Type.Label)
        Text(code.text, Modifier.padding(vertical = 6.dp, horizontal = 0.dp), Body.White, style = Type.Body, maxLines = 6, overflow = TextOverflow.Ellipsis)
        if (refused) Text("No app on this phone opens that.", color = Body.Grey, style = Type.Label)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val link = remember(code) { Uri.parse(code.text).takeIf { it.scheme?.lowercase() in OPENABLE } }
            if (link != null) Action("Open", { try { context.startActivity(Intent(Intent.ACTION_VIEW, link)) } catch (_: ActivityNotFoundException) { refused = true } })
            Action("Copy", { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Code", code.text)) }, quiet = true)
            Action("Close", onClose, quiet = true)
        }
    }
}

private val OPENABLE = setOf("http", "https", "geo", "tel", "mailto", "sms", "smsto", "market", "otpauth", "bitcoin")

