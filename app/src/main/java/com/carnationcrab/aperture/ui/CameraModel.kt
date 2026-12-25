package com.carnationcrab.aperture.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaActionSound
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carnationcrab.aperture.app
import com.carnationcrab.aperture.camera.CameraEngine
import com.carnationcrab.aperture.camera.CaptureException
import com.carnationcrab.aperture.camera.Code
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Darkroom
import com.carnationcrab.aperture.camera.FilmSize
import com.carnationcrab.aperture.camera.Format
import com.carnationcrab.aperture.camera.Frame
import com.carnationcrab.aperture.camera.Lens
import com.carnationcrab.aperture.camera.Level
import com.carnationcrab.aperture.camera.Look
import com.carnationcrab.aperture.camera.Manner
import com.carnationcrab.aperture.camera.Microphone
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Point
import com.carnationcrab.aperture.camera.Reading
import com.carnationcrab.aperture.camera.Reel
import com.carnationcrab.aperture.camera.Scanner
import com.carnationcrab.aperture.camera.Setup
import com.carnationcrab.aperture.camera.Shot
import com.carnationcrab.aperture.camera.StackPlan
import com.carnationcrab.aperture.camera.Status
import com.carnationcrab.aperture.core.Blend
import com.carnationcrab.aperture.core.Bracket
import com.carnationcrab.aperture.core.Curve
import com.carnationcrab.aperture.core.Development
import com.carnationcrab.aperture.core.Distances
import com.carnationcrab.aperture.core.Focus
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Moskva
import com.carnationcrab.aperture.core.Names
import com.carnationcrab.aperture.core.Pattern
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.Drive
import com.carnationcrab.aperture.data.Finish
import com.carnationcrab.aperture.data.MoskvaSettings
import com.carnationcrab.aperture.data.Settings
import com.carnationcrab.aperture.data.Taken
import com.carnationcrab.aperture.data.Whereabouts
import java.io.IOException
import java.time.LocalDateTime
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/** What the shutter button is in the middle of. */
sealed interface Release {
    data object Ready : Release
    data class Counting(val left: Int) : Release
    
    /** [says] stands on the darkened screen when there is something to wait for. */
    data class Exposing(val shutterNs: Long?, val says: String? = null) : Release

    /** A series; [total] is null when it goes on until stopped. */
    data class Series(val done: Int, val total: Int?) : Release

    /** A long exposure, [share] of it over. */
    data class Gathering(val frames: Int, val share: Float) : Release
    data class Filming(val paused: Boolean = false, val frames: Int? = null) : Release
}

class CameraModel(private val context: Context, asked: Mode?, private val since: Long) : ViewModel() {
    private val app = context.app
    private val scope = app.scope
    val microphone = Microphone()
    val engine = CameraEngine(context, microphone)
    val lenses: List<Lens> get() = engine.lenses

    private val _settings = MutableStateFlow<Settings?>(null)
    val settings: StateFlow<Settings?> = _settings.asStateFlow()
    private val _controls = MutableStateFlow(Controls())
    val controls: StateFlow<Controls> = _controls.asStateFlow()
    private val _lens = MutableStateFlow<Lens?>(null)
    val lens: StateFlow<Lens?> = _lens.asStateFlow()
    private val _release = MutableStateFlow<Release>(Release.Ready)
    val release: StateFlow<Release> = _release.asStateFlow()
    private val _reading = MutableStateFlow<Reading?>(null)
    val reading: StateFlow<Reading?> = _reading.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    private val _saving = MutableStateFlow(0)
    val saving: StateFlow<Int> = _saving.asStateFlow()
    private val _code = MutableStateFlow<Code?>(null)
    val code: StateFlow<Code?> = _code.asStateFlow()
    private val _filmed = MutableStateFlow(0L)

    /** Microseconds filmed so far. */
    val filmed: StateFlow<Long> = _filmed.asStateFlow()

    private val looking = MutableStateFlow(false)

    /** Pictures to look back at: all of this app's, or over a locked phone only those taken since. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val taken: StateFlow<List<Taken>> = looking.flatMapLatest { if (it) app.roll.taken(since) else flowOf(null) }
        .let { flow -> MutableStateFlow<List<Taken>>(emptyList()).also { out -> viewModelScope.launch { flow.collect { l -> if (l != null) out.value = l } } } }

    private val places = Whereabouts(context) { engine.place = it }
    private val scanner = Scanner { _code.value = it }
    private val sounds by lazy { MediaActionSound() }
    private val saves = Semaphore(4)

    private var texture: SurfaceTexture? = null
    @Volatile private var visible = false
    private var setup: Setup? = null
    private var countdown: Job? = null
    private var work: Job? = null
    @Volatile private var stopping = false
    private var lastName = ""
    private var repeats = 0

    init {
        engine.onScan = scanner::look
        viewModelScope.launch {
            var s = app.prefs.current()
            if (!s.keepControls) s = s.copy(controls = Controls())
            if (asked != null) s = s.copy(mode = asked) else if (s.mode == Mode.SCAN) s = s.copy(mode = Mode.PHOTO)
            _controls.value = s.controls.lasting()
            _lens.value = lenses.firstOrNull { it.key == s.lens } ?: mainLens()
            _settings.value = s
            start()
        }
    }

    /** The one lens with enough of a picture to spare for a Moskva's narrower view. */
    val moskvaLens: Lens? get() = mainLens()

    private fun mainLens() = lenses.firstOrNull { !it.front && it.mm in 20..32 } ?: lenses.firstOrNull()

    // --- Coming and going ------------------------------------------------------------------------------------

    fun onTexture(t: SurfaceTexture) {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            texture = t
            setup = null
            start()
        }
    }

    fun show() {
        visible = true
        looking.value = true
        if (_settings.value?.location == true) places.start()
        setup = null
        start()
    }

    fun hide() {
        visible = false
        // The preview's surface goes with the screen; a new one comes when it returns.
        texture = null
        countdown?.cancel()
        if (_release.value is Release.Counting) _release.value = Release.Ready
        places.stop()
        if (_release.value !is Release.Filming) microphone.stop()
        // What is being taken is finished first; the engine closes behind it.
        stopping = true
        if (work?.isActive != true) engine.stop()
        save()
    }

    private fun save() {
        val s = _settings.value ?: return
        val controls = _controls.value.lasting()
        scope.launch { app.prefs.save(s.copy(controls = controls)) }
    }

    fun retry() {
        setup = null
        start()
    }

    /** Sets the camera up if there is a lens, a surface to draw on, and somebody looking, and if anything changed. */
    private fun start() {
        val t = texture ?: return
        val s = _settings.value ?: return
        val l = (if (s.mode == Mode.MOSKVA) moskvaLens else _lens.value) ?: return
        if (!visible) return
        // Under a film or a series only what needs no new session changes now; the rest waits for its end.
        if (work?.isActive == true) return update(s)
        val modes = if (s.mode == Mode.NIGHT) engine.phoneModes(l) else emptyList()
        val next = if (s.mode == Mode.MOSKVA) Setup(Mode.PHOTO, Format.JPEG, s.directLens, stack = s.moskva.slow) else Setup(s.mode, s.format.takeUnless { it == Format.HEIC && s.aspect.ratio != null } ?: Format.JPEG, s.directLens, s.mode == Mode.PHOTO && s.drive.drive == Drive.LONG, s.film.suited(l, s.mode), s.phoneMode.takeIf { it in modes } ?: modes.firstOrNull())
        // Sound and time lapse intervals are no business of the camera's.
        val same = setup?.let { it.copy(film = it.film.copy(sound = true, gain = 0, rawMic = false, lapseMs = 0)) == next.copy(film = next.film.copy(sound = true, gain = 0, rawMic = false, lapseMs = 0)) } == true
        if (same && next.film.sound == setup?.film?.sound && next.film.rawMic == setup?.film?.rawMic && started === l) return update(s)
        setup = next
        started = l
        _code.value = null
        engine.start(l, t, next, manner(s), controls(s))
    }

    private fun update(s: Settings) = engine.update(controls(s), manner(s))

    /** What the camera is told. A Moskva's own settings never reach the finder: as on the real one, it shows none of them. */
    private fun controls(s: Settings): Controls = if (s.mode != Mode.MOSKVA) _controls.value
    else Controls(point = Point(0.5f, 0.5f), zoom = (Moskva.zoom(moskvaLens?.mm ?: 25, s.moskva.negative).toFloat()).coerceAtLeast(1f))

    private fun manner(s: Settings): Manner = if (s.mode != Mode.MOSKVA) s.manner
    // Tones as plain as can be had: the film makes its own.
    else Manner(Look(Curve.STANDARD, sharpening = Level.OFF, noise = Level.LOW), Pattern.CENTRE, stabilise = s.stabilise, faces = false, flicker = s.flicker, quality = 97)

    private var started: Lens? = null

    /** The nearest this lens can film to what is set. */
    private fun com.carnationcrab.aperture.camera.Film.suited(l: Lens, mode: Mode) = when (mode) {
        Mode.SLOW -> {
            val at = l.slow[size] ?: l.slow.entries.firstOrNull()?.value.orEmpty()
            copy(size = if (size in l.slow) size else l.slow.keys.firstOrNull() ?: FilmSize.FHD, slowFps = at.filter { it <= slowFps }.maxOrNull() ?: at.firstOrNull() ?: 120)
        }
        Mode.VIDEO, Mode.LAPSE -> {
            val s = if (size in l.films) size else l.films.keys.firstOrNull() ?: FilmSize.FHD
            copy(size = s, fps = l.films[s]?.minByOrNull { kotlin.math.abs(it - fps) } ?: 30)
        }
        else -> this
    }

    fun onReading(r: Reading) {
        _reading.value = r
        engine.onReading(r)
    }

    // --- Settings --------------------------------------------------------------------------------------------

    private val busy get() = _release.value != Release.Ready

    fun set(change: (Controls) -> Controls) {
        _controls.update(change)
        _settings.value?.let(::update)
    }

    fun setting(change: (Settings) -> Settings) {
        val before = _settings.value ?: return
        val after = change(before)
        if (after == before) return
        _settings.value = after
        if (after.location != before.location) if (after.location) places.start() else places.stop()
        if (after.film.gain != before.film.gain) microphone.setGain(after.film.gain)
        start()
        save()
    }

    fun mode(mode: Mode) {
        if (busy || _settings.value?.mode == mode) return
        set { it.copy(point = null, meterPoint = null, exposureLocked = false, whiteLocked = false, focusLocked = false) }
        setting { it.copy(mode = mode) }
    }

    fun choose(lens: Lens) {
        if (lens === _lens.value || busy) return
        _lens.value = lens
        // What was set for one lens means little on another: each has its own limits and closest focus.
        _controls.update { c ->
            c.lasting().copy(
                focus = null, zoom = 1f, iso = lens.limits?.let { l -> c.iso?.coerceIn(l.minIso, l.maxIso) },
                shutterNs = lens.limits?.let { l -> c.shutterNs?.coerceIn(l.minTimeNs, l.maxTimeNs) }, kelvin = c.kelvin.takeIf { lens.colour != null },
            )
        }
        setting { it.copy(lens = lens.key) }
        start()
    }

    fun zoom(by: Float) {
        val l = _lens.value ?: return
        val direct = _settings.value?.directLens != false || l.physicalId == null
        val base = if (direct) l.crop else l.hostZoom
        val least = if (direct) 1f else l.minZoom / base
        set { it.copy(zoom = (it.zoom * by).coerceIn(least, (l.maxZoom / base).coerceAtLeast(least))) }
    }

    fun recall(i: Int) {
        val p = _settings.value?.presets?.getOrNull(i) ?: return
        if (busy) return
        val lens = lenses.firstOrNull { it.key == p.lens } ?: _lens.value
        _lens.value = lens
        _controls.value = p.controls
        setting { it.with(p) }
        start()
        say("C${i + 1} recalled")
    }

    fun remember(i: Int) {
        setting { s -> s.copy(presets = List(3) { n -> if (n == i) s.copy(controls = _controls.value, lens = _lens.value?.key).preset() else s.presets.getOrNull(n) }) }
        say("Saved to C${i + 1}")
    }

    /** White balance from whatever grey is under the focus point, or in the middle. */
    fun grey() {
        val at = _controls.value.point ?: Point(0.5f, 0.5f)
        viewModelScope.launch {
            val found = engine.measureGrey(at) { k, t -> set { it.copy(kelvin = k, tint = t, whiteLocked = false) } }
            if (!found) say("No grey found there. Fill the middle with a grey or white card and try again.")
        }
    }

    fun soundCheck(on: Boolean) {
        val s = _settings.value ?: return
        if (_release.value is Release.Filming) return
        microphone.setGain(s.film.gain)
        if (on && s.film.sound) microphone.start(s.film.rawMic) else microphone.stop()
    }

    fun say(text: String) { _notice.value = text }
    fun unsay() { _notice.value = null }
    fun forgetCode() { _code.value = null }

    // --- The shutter -----------------------------------------------------------------------------------------

    @Volatile private var pressed = false

    /** The button goes down. [held] is how the phone is held. */
    fun press(held: () -> Int) {
        val s = _settings.value ?: return
        if (s.mode == Mode.MOSKVA) return pressMoskva(s, held)
        pressed = true
        if (s.mode == Mode.PHOTO && s.drive.drive == Drive.BURST && _release.value == Release.Ready && s.drive.timer == 0) run { burst(s, held()) }
    }

    /** The button comes up. */
    fun lift(held: () -> Int) {
        val s = _settings.value ?: return
        if (s.mode == Mode.MOSKVA) { pressed = false; return }
        val wasBurst = s.mode == Mode.PHOTO && s.drive.drive == Drive.BURST && s.drive.timer == 0
        pressed = false
        if (wasBurst) return
        when (_release.value) {
            is Release.Counting -> {
                countdown?.cancel()
                _release.value = Release.Ready
            }
            is Release.Series, is Release.Gathering, is Release.Filming -> stopping = true
            is Release.Exposing -> Unit
            Release.Ready -> if (s.drive.timer == 0 || s.mode == Mode.SCAN) go(s, held()) else countdown = viewModelScope.launch {
                for (left in s.drive.timer downTo 1) {
                    _release.value = Release.Counting(left)
                    delay(1000)
                }
                _release.value = Release.Ready
                go(s, held())
            }
        }
    }

    private fun go(s: Settings, held: Int) {
        if (engine.status.value !is Status.Live) return
        when (s.mode) {
            Mode.SCAN, Mode.MOSKVA -> Unit
            Mode.VIDEO, Mode.SLOW, Mode.LAPSE -> run { film(s, held) }
            Mode.NIGHT -> run { single(s, held) }
            Mode.PHOTO -> run {
                when (s.drive.drive) {
                    Drive.SINGLE -> single(s, held)
                    // By self-timer there is no thumb to say how long.
                    Drive.BURST -> burst(s, held, most = 10)
                    Drive.BRACKET -> bracket(s, held)
                    Drive.FOCUS -> focusSteps(s, held)
                    Drive.INTERVAL -> interval(s, held)
                    Drive.LONG -> long(s, held)
                }
            }
        }
    }

    /** On the app's own scope: neither leaving the screen nor a busy one may lose a picture. */
    private fun run(block: suspend () -> Unit) {
        if (work?.isActive == true) return
        stopping = false
        _notice.value = null
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: CaptureException) {
                Log.w(TAG, "Not taken", e)
                say("The camera could not take that. ${e.message}.")
            } catch (e: IOException) {
                Log.w(TAG, "Not saved", e)
                say("That could not be saved. Is the phone full?")
            }
        }
        work = job
        job.invokeOnCompletion {
            _release.value = Release.Ready
            viewModelScope.launch(Dispatchers.Main) { if (visible) start() }
            if (!visible) engine.stop()
        }
        job.start()
    }

    private fun name(s: Settings): String {
        val n = Names.file(s.prefix, LocalDateTime.now())
        // Two in one second.
        return if (n == lastName) "${n}_${++repeats + 1}" else n.also { lastName = n; repeats = 0 }
    }

    private fun click(kind: Int) { if (_settings.value?.sound == true) sounds.play(kind) }

    /** Saves in the background; the shutter is free again meanwhile. */
    private suspend fun keep(exposed: CameraEngine.Exposed, s: Settings, name: (Int) -> String) {
        saves.acquire()
        _saving.update { it + 1 }
        scope.launch(Dispatchers.IO) {
            try {
                for (i in 0 until exposed.count) try {
                    exposed.shot(i).use { app.roll.keep(it, name(i), s.finish()) }
                } catch (e: CaptureException) {
                    Log.w(TAG, "Not taken", e)
                    say("The camera did not deliver a picture.")
                } catch (e: IOException) {
                    Log.w(TAG, "Not saved", e)
                    say("A picture could not be saved. Is the phone full?")
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Lost while saving", e)
                    say("A picture was lost when the camera closed.")
                }
            } finally {
                _saving.update { it - 1 }
                saves.release()
            }
        }
    }

    private fun Settings.finish() = Finish(aspect, quality, artist, copyright, look.mono && mode != Mode.NIGHT)

    private suspend fun single(s: Settings, held: Int) {
        val time = if (_controls.value.autoExposure) engine.telemetry.value.shutterNs else _controls.value.shutterNs ?: engine.telemetry.value.shutterNs
        _release.value = Release.Exposing(time, if (s.mode == Mode.NIGHT) "Hold still" else null)
        val n = name(s)
        keep(engine.take(listOf(Frame()), held) { click(MediaActionSound.SHUTTER_CLICK) }, s) { n }
    }

    private suspend fun burst(s: Settings, held: Int, most: Int = Int.MAX_VALUE) {
        val n = Names.file(s.prefix, LocalDateTime.now())
        var done = 0
        while (done == 0 || done < most && !stopping && (pressed || most != Int.MAX_VALUE)) {
            _release.value = Release.Series(done, null)
            val i = done
            keep(engine.take(listOf(Frame()), held, quick = true) { click(MediaActionSound.SHUTTER_CLICK) }, s) { "${n}_${"%03d".format(i + 1)}" }
            done++
        }
    }

    /** Takes [frames] in runs short enough that their RAW files fit in the camera's memory. */
    private suspend fun series(s: Settings, held: Int, frames: List<Frame>) {
        val at = LocalDateTime.now()
        val run = when ((engine.status.value as? Status.Live)?.format) { Format.FULL_RAW -> 1; Format.RAW, Format.RAW_JPEG -> 3; else -> 9 }
        var done = 0
        for (part in frames.chunked(run)) {
            if (stopping) break
            _release.value = Release.Series(done, frames.size)
            val first = done
            keep(engine.take(part, held, quick = done > 0) { click(MediaActionSound.SHUTTER_CLICK); _release.value = Release.Series(first + it + 1, frames.size) }, s) { Names.file(s.prefix, at, first + it + 1) }
            done += part.size
        }
    }

    private suspend fun bracket(s: Settings, held: Int) {
        val (base, limits) = engine.exposure() ?: throw CaptureException("This lens takes no exposure by hand")
        val shutterHeld = _controls.value.shutterNs != null && _controls.value.iso == null
        series(s, held, Bracket.offsets(s.drive.bracketFrames, s.drive.bracketStep).map { ev ->
            // In shutter priority the shutter is what matters, so ISO does the work.
            Frame(Metering.brighter(base, ev, limits, if (shutterHeld) base.timeNs else limits.maxTimeNs))
        })
    }

    private suspend fun focusSteps(s: Settings, held: Int) {
        val closest = _lens.value?.closestFocus ?: 0f
        if (closest <= 0) throw CaptureException("This lens has fixed focus")
        val exposure = engine.exposure()?.first
        series(s, held, Focus.steps((s.drive.focusNear ?: closest).coerceAtMost(closest), s.drive.focusFar.coerceAtMost(closest), s.drive.focusFrames).map { Frame(exposure, it) })
    }

    private suspend fun interval(s: Settings, held: Int) {
        val at = LocalDateTime.now()
        val total = s.drive.intervalFrames.takeIf { it > 0 }
        val began = SystemClock.elapsedRealtime()
        var done = 0
        while (!stopping && (total == null || done < total)) {
            val i = done
            _release.value = Release.Series(done, total)
            keep(engine.take(listOf(Frame()), held) { click(MediaActionSound.SHUTTER_CLICK) }, s) { Names.file(s.prefix, at, i + 1) }
            done++
            _release.value = Release.Series(done, total)
            if (done == total) break
            // Counted from the start, so it does not drift; what was missed is not made up for.
            val every = s.drive.intervalSeconds * 1000L
            var due = began + done * every
            while (due < SystemClock.elapsedRealtime()) due += every
            while (!stopping && SystemClock.elapsedRealtime() < due) delay(minOf(100, (due - SystemClock.elapsedRealtime()).coerceAtLeast(1)))
        }
    }

    private suspend fun long(s: Settings, held: Int) {
        val n = name(s)
        val began = SystemClock.elapsedRealtime()
        val total = s.drive.longSeconds * 1000L
        _release.value = Release.Gathering(0, 0f)
        click(MediaActionSound.START_VIDEO_RECORDING)
        val shot = engine.stack(StackPlan(total, s.drive.longBlend), held, { stopping }) { _release.value = Release.Gathering(it, ((SystemClock.elapsedRealtime() - began).toFloat() / total).coerceAtMost(1f)) }
        click(MediaActionSound.STOP_VIDEO_RECORDING)
        _release.value = Release.Exposing(null, "Developing")
        withContext(Dispatchers.IO) { shot.use { app.roll.keep(it, n, s.finish()) } }
    }

    // --- Moskva-5 --------------------------------------------------------------------------------------------

    private val darkroom by lazy { Darkroom() }

    /** Long enough that only many frames together show what moved, or how long the button was held. */
    private val MoskvaSettings.slow get() = seconds.let { it == null || it >= 0.5 }

    fun moskva(change: (MoskvaSettings) -> MoskvaSettings) = setting { it.copy(moskva = change(it.moskva)) }

    /** The button is locked until the film is wound on, and does nothing until the shutter is cocked. */
    private fun pressMoskva(s: Settings, held: () -> Int) {
        val m = s.moskva
        if (_release.value is Release.Counting) {
            countdown?.cancel()
            _release.value = Release.Ready
            return
        }
        if (busy) return
        when {
            m.finished -> return say("The roll is finished. Touch the film to load another.")
            !m.wound -> return say("Wind the film on first.")
            !m.cocked -> return say("Cock the shutter first.")
            engine.status.value !is Status.Live -> return
        }
        pressed = true
        if (!m.timer) return run { moskva(s, held()) }
        countdown = viewModelScope.launch {
            for (left in 10 downTo 1) {
                _release.value = Release.Counting(left)
                delay(1000)
            }
            _release.value = Release.Ready
            // Nobody holds the button then, so B is a second.
            run { moskva(if (m.seconds == null) s.copy(moskva = m.copy(speed = 1)) else s, held()) }
        }
    }

    private suspend fun moskva(s: Settings, held: Int) {
        val m = s.moskva
        val lens = moskvaLens ?: throw CaptureException("There is no camera to work with")
        val (metered, limits) = engine.exposure() ?: throw CaptureException("The light has not been measured yet")
        val light = Metering.lightValue(metered, lens.aperture ?: 1.7)
        val focus = m.dioptres.toFloat().coerceAtMost(lens.closestFocus)
        // Open for as long as the Moskva's shutter would be, unless the phone's fixed opening lets in too much light for
        // that. Brightness is the film's affair and comes later, so the phone's picture itself is always well exposed.
        fun exposure(longest: Double): Metering.Exposure {
            val time = minOf(longest * Stops.SECOND, metered.product / limits.minIso).toLong().coerceIn(limits.minTimeNs, limits.maxTimeNs)
            return Metering.Exposure(time, (metered.product / time).roundToInt().coerceIn(limits.minIso, limits.maxIso))
        }
        val quick = exposure(1 / 60.0)
        // In very little light the phone falls short too, and the film should not have to pay for that.
        val lacking = log2(metered.product / exposure(m.seconds ?: 0.25).product)
        val sweeps = if (plan(m, lens, m.seconds ?: 1.0, light)(4000).needsDistance) Distances.SWEEP.map { it.toFloat() }.filter { it <= lens.closestFocus } else emptyList()
        val name = name(s)
        // The picture first, then the sweep. Fetched only once the shutter is free again.
        val fetch: suspend () -> List<Shot>
        val open: Double
        if (m.slow) {
            _release.value = Release.Gathering(0, 0f)
            val before = sweeps.map { engine.stack(StackPlan(0, Blend.AVERAGE, quick, it, most = 1), held, { false }) {} }
            val total = m.seconds?.let { (it * 1000).toLong() }
            val began = SystemClock.elapsedRealtime()
            click(MediaActionSound.SHUTTER_CLICK)
            val main = engine.stack(StackPlan(total ?: BULB_MS, Blend.AVERAGE, exposure(m.seconds ?: 0.25), focus), held, { total == null && !pressed }) {
                _release.value = Release.Gathering(it, total?.let { t -> ((SystemClock.elapsedRealtime() - began).toFloat() / t).coerceAtMost(1f) } ?: 0f)
            }
            open = m.seconds ?: ((SystemClock.elapsedRealtime() - began) / 1000.0)
            fetch = { listOf(main) + before }
        } else {
            open = m.seconds!!
            _release.value = Release.Exposing(null, if (sweeps.isEmpty()) null else "Hold still")
            // The lens is still on its way in the first; it is not used.
            val main = Frame(exposure(open), focus)
            val taken = engine.take(listOf(main, main) + sweeps.map { Frame(quick, it) }, held, quick = true) { if (it == 1) click(MediaActionSound.SHUTTER_CLICK) }
            fetch = { List(taken.count) { taken.shot(it) }.drop(1) }
        }
        withContext(Dispatchers.Main) { moskva { it.released() } }
        saves.acquire()
        _saving.update { it + 1 }
        scope.launch(Dispatchers.IO) {
            var plates = emptyList<Shot>()
            try {
                plates = fetch()
                val main = plates.first()
                val original = main.picture!!
                val print = try {
                    darkroom.develop(
                        Darkroom.Plate(original, (main.focus ?: focus).toDouble()), plates.drop(1).mapIndexed { i, p -> Darkroom.Plate(p.picture!!, (p.focus ?: sweeps[i]).toDouble()) },
                        s.quality, System.nanoTime(), plan(m, lens, open, light, lacking),
                    )
                } catch (e: Exception) {
                    // Rather an ordinary photograph than none.
                    Log.w(TAG, "Not developed", e)
                    say("That frame could not be developed, so it was saved as the phone took it.")
                    null
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "Not developed", e)
                    say("There was not enough memory to develop that frame, so it was saved as the phone took it.")
                    null
                }
                if (print == null) app.roll.keep(main, name, s.finish()) else app.roll.keepPrint(original, print, name, s.finish(), facts(m, open), main.turn)
            } catch (e: CaptureException) {
                Log.w(TAG, "Not taken", e)
                say("The camera did not deliver that frame.")
            } catch (e: IOException) {
                Log.w(TAG, "Not saved", e)
                say("A picture could not be saved. Is the phone full?")
            } finally {
                plates.forEach { it.close() }
                _saving.update { it - 1 }
                saves.release()
            }
        }
    }

    private fun plan(m: MoskvaSettings, lens: Lens, seconds: Double, light: Double, lacking: Double = 0.0): (Int) -> Development = { long ->
        Development(long, m.negative, m.fNumber, m.dioptres, Moskva.error(light, m.fNumber, seconds, m.film.iso) + lacking, m.film, lens.pupilMm)
    }

    private fun facts(m: MoskvaSettings, seconds: Double) = mapOf(
        ExifInterface.TAG_EXPOSURE_TIME to "$seconds", ExifInterface.TAG_F_NUMBER to "${m.fNumber}", ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY to "${m.film.iso}",
        ExifInterface.TAG_FOCAL_LENGTH to "105/1", ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM to "45", ExifInterface.TAG_LENS_MODEL to "Industar-24 105 mm f/3.5 (emulated)",
        ExifInterface.TAG_IMAGE_DESCRIPTION to "Moskva-5 emulation: ${m.film.label}, ${m.negative.name.replace("SIX_NINE", "6x9").replace("SIX_SIX", "6x6")}, frame ${m.frame}",
    )

    // --- Film ------------------------------------------------------------------------------------------------

    private inner class Files(private val name: String) : Reel {
        val made = mutableListOf<Uri>()
        override fun next(): ParcelFileDescriptor {
            val (uri, fd) = app.roll.film(if (made.isEmpty()) name else "${name}_${made.size + 1}")
            made += uri
            return fd
        }
    }

    private suspend fun film(s: Settings, held: Int) {
        val reel = Files(name(s))
        val recorder = engine.recorder ?: throw CaptureException("The camera is not ready to film")
        var broken = false
        recorder.onBroken = { broken = true; stopping = true }
        microphone.setGain(s.film.gain)
        click(MediaActionSound.START_VIDEO_RECORDING)
        engine.film(reel, held)
        _release.value = Release.Filming()
        val clock = scope.launch { recorder.micros.collect { _filmed.value = it } }
        try {
            if (s.mode == Mode.LAPSE) {
                val began = SystemClock.elapsedRealtime()
                var frames = 0
                while (!stopping) {
                    engine.lapseFrame()
                    _release.value = Release.Filming(frames = ++frames)
                    val due = began + frames * s.film.lapseMs
                    while (!stopping && SystemClock.elapsedRealtime() < due) delay(minOf(100, (due - SystemClock.elapsedRealtime()).coerceAtLeast(1)))
                }
            } else while (!stopping) delay(50)
        } finally {
            val any = engine.cut()
            clock.cancel()
            reel.made.forEach { if (any) app.roll.done(it) else app.roll.delete(it) }
            click(MediaActionSound.STOP_VIDEO_RECORDING)
            _filmed.value = 0
            if (broken) say("Filming stopped by itself. Is the phone full?") else if (!any) say("That was too short to keep.")
        }
    }

    fun pauseFilm() {
        val now = _release.value as? Release.Filming ?: return
        if (_settings.value?.mode != Mode.VIDEO) return
        if (now.paused) engine.recorder?.resume() else engine.recorder?.pause()
        _release.value = now.copy(paused = !now.paused)
    }

    /** A photograph without interrupting the film. */
    fun still(held: Int) {
        val s = _settings.value ?: return
        scope.launch {
            try {
                val n = name(s)
                keep(engine.take(listOf(Frame()), held, quick = true), s) { n }
            } catch (e: CaptureException) {
                Log.w(TAG, "No still", e)
                say("No photo can be taken while filming this way.")
            }
        }
    }

    fun delete(t: Taken) { scope.launch(Dispatchers.IO) { t.all.forEach(app.roll::delete) } }

    override fun onCleared() {
        val last = work
        // Pictures still on their way are waited for.
        scope.launch {
            last?.join()
            while (_saving.value > 0) delay(100)
            microphone.stop()
            engine.release()
        }
    }

    private companion object {
        const val TAG = "Camera"
        const val BULB_MS = 600_000L
    }
}
