package com.carnationcrab.aperture.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.carnationcrab.aperture.camera.AutoFocus
import com.carnationcrab.aperture.camera.CameraEngine
import com.carnationcrab.aperture.camera.Codec
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.FilmRecorder
import com.carnationcrab.aperture.camera.Flash
import com.carnationcrab.aperture.camera.Format
import com.carnationcrab.aperture.camera.Lens
import com.carnationcrab.aperture.camera.Level
import com.carnationcrab.aperture.camera.Levels
import com.carnationcrab.aperture.camera.Look
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Steady
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Blend
import com.carnationcrab.aperture.core.Curve
import com.carnationcrab.aperture.core.Durations
import com.carnationcrab.aperture.core.Focus
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Light
import com.carnationcrab.aperture.core.Moskva
import com.carnationcrab.aperture.core.Negative
import com.carnationcrab.aperture.core.Pattern
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.core.WhiteBalance
import com.carnationcrab.aperture.data.Drive
import com.carnationcrab.aperture.data.DriveSettings
import com.carnationcrab.aperture.data.Grid
import com.carnationcrab.aperture.data.Peaking
import com.carnationcrab.aperture.data.Roll
import com.carnationcrab.aperture.data.Scope
import com.carnationcrab.aperture.data.Tools
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What is open between the picture and the shutter button. One at a time. */
enum class Tray { SHUTTER, ISO, EV, FOCUS, WHITE, FLASH, DRIVE, FORMAT, FILM, SOUND, METER, AUTOFOCUS, TOOLS, LOOK, PHONE, IRIS, TIME, ROLL }

internal val Pattern.label get() = when (this) { Pattern.EVALUATIVE -> "Scene"; Pattern.CENTRE -> "Centre"; Pattern.SPOT -> "Spot"; Pattern.HIGHLIGHT -> "Highlight" }
private val Curve.label get() = when (this) { Curve.PHONE -> "Phone"; Curve.STANDARD -> "Standard"; Curve.FLAT -> "Flat"; Curve.LOG -> "Log" }
private val Blend.label get() = when (this) { Blend.AVERAGE -> "Blur"; Blend.LIGHTEN -> "Lighten" }
private fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "\u2212${-v}" else "0"
private fun seconds(v: Int) = if (v >= 60) (if (v % 60 == 0) "${v / 60} min" else Durations.clock(v.toLong())) else "$v s"

@Composable
fun OpenTray(tray: Tray, f: Finder, on: FinderActions, open: (Tray?) -> Unit) {
    val s = f.settings
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        when (tray) {
            Tray.SHUTTER, Tray.ISO, Tray.EV -> f.lens?.let { ExposureDial(tray, f, it, on) }
            Tray.FOCUS -> f.lens?.let { FocusDial(f, it, on) }
            Tray.WHITE -> WhiteDial(f, on)
            Tray.FLASH -> Choice(if (f.mode.films || f.mode == Mode.SCAN) listOf(Flash.OFF, Flash.TORCH) else Flash.entries, f.controls.flash, Flash::label) { v -> on.controls { it.copy(flash = v) } }
            Tray.DRIVE -> DriveTray(f, on)
            Tray.FORMAT -> FormatTray(f, on)
            Tray.FILM -> FilmTray(f, on)
            Tray.SOUND -> SoundTray(f, on)
            Tray.METER -> {
                Choice(Pattern.entries, s.pattern, { it.label }) { v -> on.setting { it.copy(pattern = v) } }
                Hint(
                    when (s.pattern) {
                        Pattern.EVALUATIVE -> "The whole picture, the middle a little more"
                        Pattern.CENTRE -> "Mostly the middle"
                        Pattern.SPOT -> "Only where you touch, or the very middle"
                        Pattern.HIGHLIGHT -> "The brightest part is kept from burning out"
                    },
                )
            }
            Tray.AUTOFOCUS -> {
                Choice(AutoFocus.entries, s.focusing, AutoFocus::label) { v -> on.setting { it.copy(focusing = v) } }
                Hint(if (s.focusing == AutoFocus.CONTINUOUS) "Keeps focusing where you touch" else "Focuses once where you touch, and stays")
            }
            Tray.TOOLS -> ToolsTray(f, on, open)
            Tray.IRIS -> IrisDial(f, on)
            Tray.TIME -> TimeDial(f, on)
            Tray.ROLL -> RollTray(f, on)
            Tray.LOOK -> LookTray(f, on)
            Tray.PHONE -> {
                Choice(f.phoneModes, s.phoneMode ?: f.phoneModes.firstOrNull() ?: -1, { CameraEngine.extensionName(it).orEmpty() }) { v -> on.setting { it.copy(phoneMode = v) } }
                Hint("The phone's own processing. It sets the exposure itself.")
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), Body.Grey, style = Type.Label.copy(fontSize = Type.Small.fontSize), textAlign = TextAlign.Center)

/** A dial with the word that gives the value back to the camera. */
@Composable
private fun WithAuto(hand: Boolean, auto: () -> Unit, word: String = "Auto", dial: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(start = 8.dp).size(56.dp, 48.dp).clickable(role = Role.Button, onClick = auto).semantics { selected = !hand }, Alignment.Center) {
            Text(word, Modifier.upright(), if (hand) Body.Grey else Body.White, style = Type.Small)
        }
        dial(Modifier.weight(1f).padding(end = 8.dp))
    }
}

@Composable
private fun ExposureDial(tray: Tray, f: Finder, lens: Lens, on: FinderActions) {
    val c = f.controls
    val t = f.telemetry()
    val l = lens.limits
    when {
        tray == Tray.SHUTTER && l != null -> {
            val film = f.film
            val angles = f.settings.angle && f.mode == Mode.VIDEO
            val marks = remember(lens, f.mode, film.fps, angles) {
                if (f.mode != Mode.VIDEO) Stops.shutters(l.minTimeNs, l.maxTimeNs) else if (angles) Stops.angles(l.minTimeNs, film.fps) else Stops.filmShutters(l.minTimeNs, film.fps)
            }
            WithAuto(c.shutterNs != null, { on.controls { it.copy(shutterNs = null) } }) { m ->
                Dial(
                    "Shutter speed", marks.size, Stops.nearest(marks, f.shutterNs ?: t.shutterNs ?: (Stops.SECOND / 60)), { i -> on.controls { it.copy(shutterNs = marks[i], exposureLocked = false) } },
                    { i -> if (angles || (marks.size - i) % 3 == 0) f.shutter(marks[i]).removePrefix("1/").removeSuffix(" s").let { if (marks[i] >= Stops.SECOND * 0.29) "$it\u2033" else it } else null },
                    { f.shutter(marks[it]) }, m, c.shutterNs != null,
                )
            }
        }
        tray == Tray.ISO && l != null -> {
            val marks = remember(lens) { Stops.sensitivities(l.minIso, l.maxIso) }
            WithAuto(c.iso != null, { on.controls { it.copy(iso = null) } }) { m ->
                Dial(
                    "ISO", marks.size, Stops.nearest(marks, c.iso ?: t.iso ?: 100), { i -> on.controls { it.copy(iso = marks[i], exposureLocked = false) } },
                    { i -> if (marks[i] in FULL_ISO) "${marks[i]}" else null }, { "${marks[it]}" }, m, c.iso != null,
                )
            }
        }
        c.manualExposure -> Hint("Shutter and ISO are both yours. The scale shows how far the picture is from a middle exposure.")
        else -> {
            val reach = if (f.ownExposure) 4.0 else if (lens.evStep > 0) (minOf(-lens.evSteps.first, lens.evSteps.last) * lens.evStep).coerceAtMost(4.0) else 0.0
            val thirds = (reach * 3).roundToInt()
            WithAuto(c.ev != 0.0, { on.controls { it.copy(ev = 0.0) } }, "Zero") { m ->
                Dial(
                    "Exposure compensation", thirds * 2 + 1, (c.ev * 3).roundToInt() + thirds, { i -> on.controls { it.copy(ev = (i - thirds) / 3.0) } },
                    { i -> if ((i - thirds) % 3 == 0) Stops.formatEv((i - thirds) / 3.0) else null }, { Stops.formatEv((it - thirds) / 3.0) }, m, c.ev != 0.0,
                )
            }
        }
    }
}

private val FULL_ISO = setOf(25, 50, 100, 200, 400, 800, 1600, 3200, 6400, 12800, 25600)

@Composable
private fun FocusDial(f: Finder, lens: Lens, on: FinderActions) {
    val c = f.controls
    val t = f.telemetry()
    // Even steps along the barrel, finest where the lens looks far away.
    val steps = 97
    fun at(i: Int) = lens.closestFocus * (i / (steps - 1f)) * (i / (steps - 1f))
    val now = c.focus ?: t.focus ?: 0f
    val glass = if (f.moskva) Moskva.glass(f.moskvaExposure()?.stop ?: 8.0, f.settings.moskva.negative) else lens.glass
    WithAuto(c.focus != null, { on.controls { it.copy(focus = null) } }) { m ->
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            Dial(
                "Focus distance", steps, (sqrt((now / lens.closestFocus).coerceIn(0f, 1f)) * (steps - 1)).roundToInt(), { i -> on.controls { it.copy(focus = at(i)) } },
                { i -> if (i % 8 == 0) Focus.format(at(i)).removeSuffix(" m") else null }, { Focus.format(at(it)) }, Modifier.weight(1f), c.focus != null, onTurning = on::turningFocus,
            )
            if (glass != null) Box(
                Modifier.size(52.dp, 48.dp).clickable(role = Role.Button) { on.controls { it.copy(focus = (1 / glass.hyperfocalM).toFloat().coerceAtMost(lens.closestFocus)) } }
                    .semantics { contentDescription = "Hyperfocal distance" },
                Alignment.Center,
            ) { Text("Hyp", Modifier.upright(), Body.Grey, style = Type.Small) }
        }
    }
    if (glass != null) {
        val (near, far) = glass.depth(now)
        Hint("Sharp from ${Focus.metres(near)} to ${Focus.metres(far)}" + if (lens.focusMeasured) "" else ", roughly")
    }
}

@Composable
private fun WhiteDial(f: Finder, on: FinderActions) {
    val c = f.controls
    val t = f.telemetry()
    var tinting by remember { mutableStateOf(false) }
    val step = WhiteBalance.KELVIN_STEP
    val least = WhiteBalance.MIN_KELVIN
    val most = WhiteBalance.MAX_TINT
    val now = c.kelvin ?: t.kelvin ?: 5500
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun Chip(text: String, chosen: Boolean, says: String = text, click: () -> Unit) = Box(
            Modifier.height(40.dp).clickable(role = Role.Button, onClick = click).padding(horizontal = 11.dp).semantics { selected = chosen; contentDescription = says }, Alignment.Center,
        ) { Text(text, color = if (chosen) Body.Hand else Body.Grey, style = Type.Small) }
        Chip("Grey card", false, "Measure from a grey card", on::grey)
        Chip("Lock", c.whiteLocked, "Hold the automatic white balance") { on.controls { it.copy(kelvin = null, tint = 0, whiteLocked = !it.whiteLocked) } }
        for (l in Light.entries) Chip(l.label, c.kelvin == l.kelvin && c.tint == l.tint) { on.controls { it.copy(kelvin = l.kelvin, tint = l.tint, whiteLocked = false) } }
    }
    WithAuto(c.kelvin != null, { on.controls { it.copy(kelvin = null, tint = 0, whiteLocked = false) } }) { m ->
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            if (tinting) Dial(
                "Tint", most + 1, (c.tint + most) / 2, { i -> on.controls { it.copy(tint = i * 2 - most, kelvin = it.kelvin ?: now) } },
                { i -> (i * 2 - most).takeIf { it % 10 == 0 }?.let(::signed) }, { signed(it * 2 - most) }, Modifier.weight(1f), c.tint != 0,
            ) else Dial(
                "Colour temperature", (WhiteBalance.MAX_KELVIN - least) / step + 1, (now - least) / step, { i -> on.controls { it.copy(kelvin = least + i * step, whiteLocked = false) } },
                { i -> if (i % 5 == 0) "${least + i * step}" else null }, { "${least + it * step} kelvin" }, Modifier.weight(1f), c.kelvin != null,
            )
            Box(Modifier.size(56.dp, 48.dp).clickable(role = Role.Button) { tinting = !tinting }, Alignment.Center) {
                Text(if (tinting) "Kelvin" else if (c.tint == 0) "Tint" else signed(c.tint), Modifier.upright(), if (c.tint != 0 && !tinting) Body.Hand else Body.Grey, style = Type.Small)
            }
        }
    }
}

@Composable
private fun DriveTray(f: Finder, on: FinderActions) {
    val d = f.settings.drive
    fun set(change: (DriveSettings) -> DriveSettings) = on.setting { it.copy(drive = change(it.drive)) }
    if (f.mode == Mode.PHOTO) Choice(Drive.entries, d.drive, Drive::label) { v -> set { it.copy(drive = v) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        when (if (f.mode == Mode.PHOTO) d.drive else Drive.SINGLE) {
            Drive.SINGLE, Drive.BURST -> Unit
            Drive.BRACKET -> {
                Stepper("Frames", listOf(3, 5, 7, 9), d.bracketFrames, { "$it" }) { v -> set { it.copy(bracketFrames = v) } }
                Stepper("Apart", listOf(1 / 3.0, 2 / 3.0, 1.0, 4 / 3.0, 2.0, 3.0), d.bracketStep, { "${Stops.formatEv(it).removePrefix("+")} EV" }) { v -> set { it.copy(bracketStep = v) } }
            }
            Drive.FOCUS -> {
                Stepper("Frames", listOf(3, 5, 8, 12, 20, 30, 50), d.focusFrames, { "$it" }) { v -> set { it.copy(focusFrames = v) } }
                val now = f.controls.focus ?: f.telemetry().focus
                Cell("From", d.focusNear?.let(Focus::format) ?: "Closest", spoken = "First focus distance, set to where the lens is now") { set { it.copy(focusNear = now) } }
                Cell("To", Focus.format(d.focusFar), spoken = "Last focus distance, set to where the lens is now") { now?.let { n -> set { it.copy(focusFar = n) } } }
            }
            Drive.INTERVAL -> {
                Stepper("Every", listOf(1, 2, 3, 5, 10, 15, 30, 60, 120, 300, 600), d.intervalSeconds, ::seconds) { v -> set { it.copy(intervalSeconds = v) } }
                Stepper("Frames", listOf(0, 10, 30, 60, 120, 300, 600, 1000), d.intervalFrames, { if (it == 0) "No end" else "$it" }) { v -> set { it.copy(intervalFrames = v) } }
            }
            Drive.LONG -> {
                Stepper("Exposure", listOf(1, 2, 4, 8, 10, 15, 30, 60, 120, 240, 480, 900), d.longSeconds, ::seconds) { v -> set { it.copy(longSeconds = v) } }
                Stepper("Light", Blend.entries, d.longBlend, { it.label }) { v -> set { it.copy(longBlend = v) } }
            }
        }
        Stepper("Self-timer", listOf(0, 2, 3, 5, 10, 20), d.timer, { if (it == 0) "Off" else "$it s" }) { v -> set { it.copy(timer = v) } }
    }
    if (f.mode == Mode.PHOTO) when (d.drive) {
        Drive.BURST -> Hint("Hold the shutter button. Self-timer takes ten.")
        Drive.FOCUS -> Hint("Touch From or To to take the lens's present distance")
        Drive.LONG -> Hint(if (d.longBlend == Blend.AVERAGE) "Many frames as one: movement blurs, noise falls. Use a tripod." else "Every pixel keeps its brightest moment, for light trails. Use a tripod.")
        else -> Unit
    }
}

@Composable
private fun FormatTray(f: Finder, on: FinderActions) {
    val s = f.settings
    val l = f.lens ?: return
    val offered = buildList {
        if (l.rawSize != null) { add(Format.RAW_JPEG); add(Format.RAW) }
        add(Format.JPEG)
        if (!f.long) {
            if (l.heicSize != null) add(Format.HEIC)
            if (l.hdrSize != null) add(Format.HDR)
            if (l.crop == 1f && l.fullJpegSize != null) add(Format.FULL)
            if (l.crop == 1f && l.fullRawSize != null) add(Format.FULL_RAW)
        }
    }
    Choice(offered, s.format, Format::label) { v -> on.setting { it.copy(format = v) } }
    Choice(Aspect.entries, s.aspect, Aspect::label) { v -> on.setting { it.copy(aspect = v) } }
    val written = f.live?.format
    val left = remember(s.format, f.latest) { Roll.picturesLeft(s.format) }
    Hint(
        when {
            written != null && written != s.format -> "This lens writes ${written.label} here"
            s.aspect.ratio != null && s.format.name.contains("RAW") -> "The JPG is cropped, the RAW stays whole. Room for $left."
            else -> "Room for $left"
        },
    )
}

@Composable
private fun FilmTray(f: Finder, on: FinderActions) {
    val film = f.settings.film
    val l = f.lens ?: return
    fun set(change: (com.carnationcrab.aperture.camera.Film) -> com.carnationcrab.aperture.camera.Film) = on.setting { it.copy(film = change(it.film)) }
    val sizes = if (f.mode == Mode.SLOW) l.slow else l.films
    if (sizes.isEmpty()) return Hint("This lens does not film this way")
    val size = film.size.takeIf { it in sizes } ?: sizes.keys.first()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Stepper("Size", sizes.keys.sortedBy { it.height }, size, { it.label }) { v -> set { it.copy(size = v) } }
        when (f.mode) {
            Mode.SLOW -> Stepper("Slowed", sizes.getValue(size), film.slowFps, { "${it / 30}\u00D7" }) { v -> set { it.copy(slowFps = v) } }
            Mode.LAPSE -> Stepper("Frame every", listOf(500L, 1000, 2000, 3000, 5000, 10_000, 15_000, 30_000, 60_000), film.lapseMs, { if (it < 1000) "0.5 s" else seconds((it / 1000).toInt()) }) { v -> set { it.copy(lapseMs = v) } }
            else -> Stepper("Frames a second", sizes.getValue(size), film.fps, { "$it" }) { v -> set { it.copy(fps = v) } }
        }
    }
    val codecs = remember(size, film.fps, l) { Codec.entries.filter { (it != Codec.HDR || l.hdrFilm && f.mode == Mode.VIDEO) && FilmRecorder.can(it, size, if (f.mode == Mode.VIDEO) film.fps else 30) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        if (codecs.isNotEmpty()) Stepper("Codec", codecs, film.codec, Codec::label) { v -> set { it.copy(codec = v) } }
        val rate = film.bitRate(size, if (f.mode == Mode.VIDEO) film.fps else 30)
        Stepper("Data rate", listOf(0.5f, 1f, 1.5f, 2f, 3f), film.quality, { "${rate / 1_000_000} Mb/s" }) { v -> set { it.copy(quality = v) } }
        if (f.mode == Mode.VIDEO) Stepper("Steadied", Steady.entries, film.steady, Steady::label) { v -> set { it.copy(steady = v) } }
    }
    val left = remember(film, f.latest) { Roll.secondsLeft(film.bitRate(size, film.fps)) }
    Hint(
        when (f.mode) {
            Mode.LAPSE -> "One second of film for every ${seconds((film.lapseMs * 30 / 1000).toInt())}"
            Mode.SLOW -> "Exposure is the phone's in slow motion, and there is no sound"
            else -> "Room for ${Durations.clock(left)}"
        },
    )
}

@Composable
private fun SoundTray(f: Finder, on: FinderActions) {
    val film = f.settings.film
    val idle = !f.busy
    DisposableEffect(film.sound, film.rawMic, idle) {
        if (idle) on.soundCheck(true)
        onDispose { if (idle) on.soundCheck(false) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Stepper("Sound", listOf(false, true), film.sound, { if (it) "On" else "Off" }) { v -> on.setting { it.copy(film = it.film.copy(sound = v)) } }
        Stepper("Gain", (-12..24 step 3).toList(), film.gain, { "${signed(it)} dB" }) { v -> on.setting { it.copy(film = it.film.copy(gain = v)) } }
        Stepper("Microphone", listOf(false, true), film.rawMic, { if (it) "Untouched" else "Levelled" }) { v -> on.setting { it.copy(film = it.film.copy(rawMic = v)) } }
    }
    LevelBars(f.levels, Modifier.padding(horizontal = 24.dp, vertical = 8.dp).fillMaxWidth().height(18.dp))
}

/** Two bars from −60 dB, white to −12, amber to −3, red above: where film sound is watched. */
@Composable
fun LevelBars(levels: () -> Levels?, modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = "Sound level" }) {
        val l = levels() ?: Levels()
        val h = (size.height - 4.dp.toPx()) / 2
        fun x(db: Float) = ((db + 60) / 60).coerceIn(0f, 1f) * size.width
        listOf(l.left, l.right).forEachIndexed { i, v ->
            val y = i * (h + 4.dp.toPx())
            drawRect(Body.Line, Offset(0f, y), Size(size.width, h))
            val to = x(if (v <= 0.001f) -60f else 20 * log10(v))
            for ((from, until, ink) in listOf(Triple(-60f, -12f, Body.White), Triple(-12f, -3f, Body.Hand), Triple(-3f, 0f, Body.Record))) {
                val a = x(from)
                val b = minOf(x(until), to)
                if (b > a) drawRect(ink, Offset(a, y), Size(b - a, h))
            }
        }
        for (db in listOf(-12f, -3f)) drawLine(Body.Black, Offset(x(db), 0f), Offset(x(db), size.height), 1.dp.toPx())
    }
}

private fun <T> List<T>.after(v: T) = this[(indexOf(v) + 1) % size]

@Composable
private fun ToolsTray(f: Finder, on: FinderActions, open: (Tray?) -> Unit) {
    val s = f.settings
    val t = s.tools
    fun set(change: (Tools) -> Tools) = on.setting { it.copy(tools = change(it.tools)) }
    fun onOff(v: Boolean) = if (v) "On" else "Off"
    Row(Modifier.fillMaxWidth().height(52.dp)) {
        Cell("Grid", t.grid.label) { set { it.copy(grid = Grid.entries.after(it.grid)) } }
        Cell("Level", onOff(t.level)) { set { it.copy(level = !it.level) } }
        Cell("Scope", t.scope.label) { set { it.copy(scope = Scope.entries.after(it.scope)) } }
        Cell("Zebra", t.zebra?.let { "$it %" } ?: "Off") { set { it.copy(zebra = listOf(null, 70, 85, 95, 100).after(it.zebra)) } }
    }
    Row(Modifier.fillMaxWidth().height(52.dp)) {
        Cell("Peaking", t.peaking.label) { set { it.copy(peaking = Peaking.entries.after(it.peaking)) } }
        Cell("Focus zoom", onOff(t.loupe)) { set { it.copy(loupe = !it.loupe) } }
        Cell("False colour", onOff(t.falseColour)) { set { it.copy(falseColour = !it.falseColour) } }
        Cell("Look", if (s.look == Look()) "Phone" else "Own", hand = s.look != Look(), enabled = !f.moskva) { open(Tray.LOOK) }
    }
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
        for (i in 0..2) {
            val kept = s.presets.getOrNull(i)
            Box(
                Modifier.weight(1f).height(48.dp).combinedClickable(role = Role.Button, onLongClickLabel = "Save the present settings", onClickLabel = "Recall", onLongClick = { on.remember(i) }) {
                    if (kept == null) on.remember(i) else on.recall(i)
                }.semantics { contentDescription = "Preset C${i + 1}, ${if (kept == null) "empty" else "saved"}" },
                Alignment.Center,
            ) { Text(if (kept == null) "C${i + 1}  Save" else "C${i + 1}  Recall", color = if (kept == null) Body.Grey else Body.White, style = Type.Small) }
        }
    }
    Hint("Hold C1, C2 or C3 to save everything as it is set now")
}

private enum class LookPart(val label: String) { CONTRAST("Contrast"), SHADOWS("Shadows"), COLOUR("Colour") }

@Composable
private fun LookTray(f: Finder, on: FinderActions) {
    val k = f.settings.look
    var part by remember { mutableStateOf(LookPart.CONTRAST) }
    fun set(change: (Look) -> Look) = on.setting { it.copy(look = change(it.look)) }
    fun value(p: LookPart) = when (p) { LookPart.CONTRAST -> k.contrast; LookPart.SHADOWS -> k.shadows; LookPart.COLOUR -> k.saturation }
    if (f.lens?.canCurve != false) Choice(Curve.entries, k.curve, { it.label }) { v -> set { it.copy(curve = v) } }
    Row(Modifier.fillMaxWidth().height(52.dp)) {
        for (p in LookPart.entries) {
            if (p != LookPart.COLOUR && f.lens?.canCurve == false) continue
            Cell(p.label, if (p == LookPart.COLOUR && k.mono) "None" else signed(value(p)), hand = value(p) != 0, selected = part == p) { part = p }
        }
        Cell("Mono", if (k.mono) "On" else "Off", hand = k.mono) { set { it.copy(mono = !it.mono) } }
        Cell("Sharpen", k.sharpening.label, hand = k.sharpening != Level.HIGH) { set { it.copy(sharpening = Level.entries.after(it.sharpening)) } }
        Cell("Denoise", k.noise.label, hand = k.noise != Level.HIGH) { set { it.copy(noise = Level.entries.after(it.noise)) } }
    }
    WithAuto(k != Look(), { set { Look() } }, "Reset") { m ->
        Dial(
            part.label, 11, value(part) + 5,
            { i -> set { when (part) { LookPart.CONTRAST -> it.copy(contrast = i - 5); LookPart.SHADOWS -> it.copy(shadows = i - 5); LookPart.COLOUR -> it.copy(saturation = i - 5) } } },
            { i -> if (i % 5 == 0) signed(i - 5) else null }, { signed(it - 5) }, m, value(part) != 0,
        )
    }
    if (k.ownCurve) Hint("Your own tones turn off the phone's: expect less help with shadows and highlights")
}

// --- Moskva-5 ------------------------------------------------------------------------------------------------

@Composable
private fun IrisDial(f: Finder, on: FinderActions) {
    val m = f.settings.moskva
    val now = m.iris ?: f.moskvaExposure()?.stop ?: 8.0
    WithAuto(m.iris != null, { on.setting { it.copy(moskva = it.moskva.copy(iris = null)) } }) { mod ->
        Dial(
            "Aperture", Moskva.stops.size, Stops.nearest(Moskva.stops, now), { i -> on.setting { it.copy(moskva = it.moskva.copy(iris = Moskva.stops[i])) } },
            { i -> if (i % 2 == 0) Stops.plain(Moskva.stops[i], 1) else null }, { "f/${Stops.plain(Moskva.stops[it], 1)}" }, mod, m.iris != null, gap = 18.dp,
        )
    }
    MoskvaAdvice(f, on)
}

@Composable
private fun TimeDial(f: Finder, on: FinderActions) {
    val m = f.settings.moskva
    val now = m.time ?: f.moskvaExposure()?.seconds ?: 0.01
    fun ns(i: Int) = (Moskva.speeds[i] * Stops.SECOND).toLong()
    WithAuto(m.time != null, { on.setting { it.copy(moskva = it.moskva.copy(time = null)) } }) { mod ->
        Dial(
            "Shutter speed", Moskva.speeds.size, Stops.nearest(Moskva.speeds, now), { i -> on.setting { it.copy(moskva = it.moskva.copy(time = Moskva.speeds[i])) } },
            { i -> Stops.formatShutter(ns(i)).removePrefix("1/").replace(" s", "\u2033") }, { Stops.formatShutter(ns(it)) }, mod, m.time != null, gap = 36.dp,
        )
    }
    MoskvaAdvice(f, on)
}

@Composable
private fun RollTray(f: Finder, on: FinderActions) {
    val m = f.settings.moskva
    FilmChoice(f, on)
    Hint(
        when (m.film) {
            Emulsion.FOTO_32 -> "Black and white, about ISO 40. Fine and crisp."
            Emulsion.FOTO_65 -> "Black and white, about ISO 80. The usual film."
            Emulsion.FOTO_130 -> "Black and white, about ISO 160. Softer, with more grain."
            Emulsion.FOTO_250 -> "Black and white, about ISO 320. For poor light; coarse."
            Emulsion.COLOUR_32 -> "Colour, about ISO 40"
        },
    )
    Choice(Negative.entries, m.negative, Negative::label) { v -> on.setting { it.copy(moskva = it.moskva.copy(negative = v)) } }
}

@Composable
private fun FilmChoice(f: Finder, on: FinderActions) =
    Choice(Emulsion.entries, f.settings.moskva.film, { if (it.colour) "Colour" else it.label }, spoken = Emulsion::label) { v -> on.setting { it.copy(moskva = it.moskva.copy(film = v)) } }

/** In place of the lenses, for a camera that has one. */
@Composable
fun MoskvaRow(f: Finder, on: FinderActions) = Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    FilmChoice(f, on)
    MoskvaAdvice(f, on)
}

/** What is worth knowing now: a better exposure if this one is off, which a touch takes over; else what will be sharp. */
@Composable
private fun MoskvaAdvice(f: Finder, on: FinderActions) {
    val m = f.settings.moskva
    val set = f.moskvaExposure()
    val light = f.light()
    if (set != null && light != null && m.iris != null && abs(set.error) > 0.4) {
        val better = Moskva.suggest(light, m.film.iso, m.iris)
        val off = Stops.formatEv(abs(set.error)).removePrefix("+")
        Text(
            "$off EV ${if (set.error > 0) "over" else "under"}. Use ${Stops.formatShutter((better * Stops.SECOND).toLong())} at f/${Stops.plain(m.iris, 1)}",
            Modifier.clickable(role = Role.Button, onClickLabel = "Use the suggested exposure") { on.setting { it.copy(moskva = it.moskva.copy(time = better)) } }.padding(horizontal = 24.dp, vertical = 6.dp),
            Body.Hand, style = Type.Small, textAlign = TextAlign.Center,
        )
        return
    }
    val focus = f.controls.focus ?: f.telemetry().focus ?: return
    val (near, far) = Moskva.glass(set?.stop ?: 8.0, m.negative).depth(focus)
    Hint("Sharp from ${Focus.metres(near)} to ${Focus.metres(far)}")
}

/** The lenses, by the angle they see. */
@Composable
fun LensRow(f: Finder, on: FinderActions) {
    val current = f.lens
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.Center, Alignment.CenterVertically) {
        for (l in f.lenses.filter { !it.front }) {
            val chosen = l === current
            Box(
                Modifier.size(68.dp, 48.dp).clickable(enabled = !f.busy, role = Role.RadioButton) { if (chosen) on.controls { it.copy(zoom = 1f) } else on.lens(l) }
                    .semantics { selected = chosen; contentDescription = "${l.mm} millimetre lens" },
                Alignment.Center,
            ) {
                Text(
                    if (chosen) "${f.mm} mm" else "${l.mm}", Modifier.upright(), if (!chosen) Body.Grey else if (f.controls.zoom != 1f) Body.Hand else Body.White,
                    style = if (chosen) Type.Figure else Type.Small, softWrap = false,
                )
            }
        }
        val front = f.lenses.firstOrNull { it.front }
        val back = f.lenses.firstOrNull { !it.front && it.mm in 20..32 } ?: f.lenses.firstOrNull { !it.front }
        if (current?.front == true) Text("${f.mm} mm", Modifier.width(68.dp).upright(), Body.White, style = Type.Figure, textAlign = TextAlign.Center, softWrap = false)
        if (front != null && back != null) {
            val facing = current?.front == true
            IconAction(Icons.Flip, if (facing) "Back camera" else "Front camera", { on.lens(if (facing) back else front) }, tint = if (facing) Body.White else Body.Grey, enabled = !f.busy)
        }
    }
}

internal fun unlocked(c: Controls) = c.copy(exposureLocked = false, focusLocked = false)
