package com.carnationcrab.aperture

import android.Manifest
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.carnationcrab.aperture.camera.CameraEngine
import com.carnationcrab.aperture.camera.Codec
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Darkroom
import com.carnationcrab.aperture.camera.Film
import com.carnationcrab.aperture.camera.Format
import com.carnationcrab.aperture.camera.Frame
import com.carnationcrab.aperture.camera.Lens
import com.carnationcrab.aperture.camera.Look
import com.carnationcrab.aperture.camera.Manner
import com.carnationcrab.aperture.camera.Microphone
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.PreviewRenderer
import com.carnationcrab.aperture.camera.Reading
import com.carnationcrab.aperture.camera.Reel
import com.carnationcrab.aperture.camera.Setup
import com.carnationcrab.aperture.camera.StackPlan
import com.carnationcrab.aperture.camera.Status
import com.carnationcrab.aperture.camera.cameraReport
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Blend
import com.carnationcrab.aperture.core.Curve
import com.carnationcrab.aperture.core.Development
import com.carnationcrab.aperture.core.Distances
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Negative
import com.carnationcrab.aperture.core.Pattern
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.Finish
import com.carnationcrab.aperture.data.Roll
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The camera engine on whatever phone this runs on: every kind of picture and film, saved and read back. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val roll = Roll(context)
    private val made = mutableListOf<Uri>()
    private lateinit var engine: CameraEngine
    private lateinit var screen: Screen

    /** The preview without a screen: the same renderer, drawing where nobody looks. */
    private class Screen(engine: () -> CameraEngine) {
        val thread = HandlerThread("gl").apply { start() }
        val handler = Handler(thread.looper)
        lateinit var texture: SurfaceTexture
        val frames = AtomicInteger()
        @Volatile var reading: Reading? = null
        private lateinit var renderer: PreviewRenderer

        init {
            val ready = CountDownLatch(1)
            handler.post {
                val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)
                val config = arrayOfNulls<EGLConfig>(1)
                EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, config, 0, 1, IntArray(1), 0)
                val gl = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
                val surface = EGL14.eglCreatePbufferSurface(display, config[0], intArrayOf(EGL14.EGL_WIDTH, 96, EGL14.EGL_HEIGHT, 128, EGL14.EGL_NONE), 0)
                EGL14.eglMakeCurrent(display, surface, surface, gl)
                renderer = PreviewRenderer({ texture = it }, { handler.post { renderer.onDrawFrame(null); frames.incrementAndGet() } }, { reading = it; engine().onReading(it) })
                renderer.onSurfaceCreated(null, null)
                renderer.onSurfaceChanged(null, 96, 128)
                ready.countDown()
            }
            ready.await()
        }
    }

    @Before fun open() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        for (p in listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) automation.grantRuntimePermission(context.packageName, p)
        engine = CameraEngine(context, Microphone())
        screen = Screen { engine }
    }

    @After fun close() {
        engine.release()
        screen.thread.quitSafely()
        made.forEach(roll::delete)
    }

    private val emulated = Build.HARDWARE == "ranchu"
    private val main: Lens get() = engine.lenses.first { !it.front }

    private suspend fun start(setup: Setup, controls: Controls = Controls(), manner: Manner = Manner(), lens: Lens = main): Status.Live {
        engine.start(lens, screen.texture, setup, manner, controls)
        delay(200)
        val s = withTimeout(WAIT) { engine.status.first { it is Status.Live || it is Status.Failed } }
        assertTrue("$s", s is Status.Live)
        val before = screen.frames.get()
        withTimeout(WAIT) { while (screen.frames.get() < before + 5 || engine.telemetry.value.iso == null) delay(50) }
        Log.i(TAG, "Live: ${setup.mode} direct=${(s as Status.Live).direct} format=${s.format}")
        return s
    }

    private fun open(uri: Uri) = context.contentResolver.openInputStream(uri)!!
    private fun listed(uri: Uri) = roll.list(0).first { uri in it.all }

    @Test fun report() {
        cameraReport(engine.lenses, engine::phoneModes).lines().forEach { Log.i(TAG, it) }
        assertTrue(engine.lenses.isNotEmpty())
    }

    @Test fun everyLensOpens() = runBlocking {
        for (l in engine.lenses) start(Setup(), lens = l)
    }

    @Test fun rawAndJpeg() = runBlocking {
        val live = start(Setup(format = Format.RAW_JPEG))
        val shot = engine.take(listOf(Frame()), 0).shot(0)
        val uri = shot.use { roll.keep(it, "TEST_${System.nanoTime()}", Finish()) }.also(made::add)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { o -> open(uri).use { BitmapFactory.decodeStream(it, null, o) } }
        assertEquals(setOf(main.jpegSize!!.width, main.jpegSize!!.height), setOf(size.outWidth, size.outHeight))
        assumeTrue("This camera has no RAW", live.format == Format.RAW_JPEG)
        val raw = listed(uri).raw!!.also(made::add)
        val dng = open(raw).use { ExifInterface(it) }
        assertTrue("The RAW is upside down", dng.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) == CameraEngine.exifTurn(main.sensorOrientation))
        assertNotNull(ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, raw)) { d, i, _ -> d.setTargetSize(i.size.width / 8, i.size.height / 8) })
    }

    @Test fun exposureByHandIsWhatIsTaken() = runBlocking {
        assumeNotNull(main.limits)
        start(Setup(format = Format.JPEG), Controls(shutterNs = Stops.SECOND / 50, iso = 200))
        val shot = engine.take(listOf(Frame()), 90).shot(0)
        val exif = ExifInterface(shot.picture!!.inputStream())
        assertEquals(0.02, exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0), 0.002)
        assertEquals(200, exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0))
        shot.close()
    }

    @Test fun priorityModesSettle() = runBlocking {
        assumeNotNull(main.limits)
        start(Setup(format = Format.JPEG), Controls(shutterNs = Stops.SECOND / 100), Manner(pattern = Pattern.CENTRE))
        delay(SETTLE)
        val t = engine.telemetry.value
        Log.i(TAG, "Shutter priority settled at $t")
        val atEnd = t.iso == main.limits!!.minIso || t.iso == main.limits!!.maxIso
        assertTrue("Off by ${t.meter}", atEnd || kotlin.math.abs(t.meter!!) < 0.4)
    }

    @Test fun bracketOfFiveInRaw() = runBlocking {
        assumeNotNull(main.limits)
        start(Setup(format = Format.RAW_JPEG))
        val (base, limits) = engine.exposure()!!
        val wanted = listOf(-2.0, 0.0, 2.0).map { Metering.brighter(base, it, limits) }
        val taken = mutableListOf<Double>()
        // Twice over, so that the first run's memory must have been given back.
        repeat(2) {
            val e = engine.take(wanted.map(::Frame), 0)
            for (i in 0..2) e.shot(i).use { s ->
                val x = ExifInterface(s.picture!!.inputStream())
                taken += x.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) * x.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
                s.writeRaw?.let { w -> File.createTempFile("raw", ".dng", context.cacheDir).let { f -> f.outputStream().use(w); assertTrue(f.length() > 1_000_000); f.delete() } }
            }
        }
        Log.i(TAG, "Bracket around $base: $taken")
        assertTrue(taken[0] < taken[1] && taken[1] < taken[2])
    }

    @Test fun ownLookAndShape() = runBlocking {
        start(Setup(format = Format.JPEG), Controls(kelvin = 5000.takeIf { main.colour != null }), Manner(look = Look(Curve.STANDARD, contrast = 3, mono = true)))
        val shot = engine.take(listOf(Frame()), 0).shot(0)
        val uri = shot.use { roll.keep(it, "TEST_${System.nanoTime()}", Finish(Aspect.WIDE, 95, "A. Photographer", mono = true)) }.also(made::add)
        val t = listed(uri)
        assertEquals(16 / 9.0, maxOf(t.width, t.height).toDouble() / minOf(t.width, t.height), 0.01)
        val exif = open(uri).use { ExifInterface(it) }
        assertEquals("A. Photographer", exif.getAttribute(ExifInterface.TAG_ARTIST))
        assertTrue(exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) > 0)
        run {
            val b = open(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 16 }) }!!
            var off = 0
            for (x in 0 until b.width step 5) for (y in 0 until b.height step 5) b.getPixel(x, y).let { p -> off = maxOf(off, kotlin.math.abs((p shr 16 and 255) - (p and 255))) }
            assertTrue("Off grey by $off", off < 14)
        }
    }

    @Test fun longExposure() = runBlocking {
        for (blend in Blend.entries) {
            start(Setup(format = Format.RAW_JPEG, stack = true))
            val frames = AtomicInteger()
            val shot = engine.stack(StackPlan(2000, blend), 0, { false }) { frames.set(it) }
            val uri = shot.use { roll.keep(it, "TEST_${System.nanoTime()}", Finish()) }.also(made::add)
            val t = listed(uri)
            t.raw?.let(made::add)
            Log.i(TAG, "$blend: ${frames.get()} frames, ${t.width} x ${t.height}, RAW ${t.raw != null}")
            assertTrue(frames.get() >= 1 && t.width > 0)
            assertEquals("RAW was asked for", main.rawSize != null, t.raw != null)
            // And the camera goes on.
            val seen = screen.frames.get()
            withTimeout(WAIT) { while (screen.frames.get() < seen + 3) delay(50) }
        }
    }

    private inner class OneReel : Reel {
        val uris = mutableListOf<Uri>()
        override fun next(): ParcelFileDescriptor = roll.film("TEST_${System.nanoTime()}").let { (u, fd) -> uris += u; made += u; fd }
    }

    private class Track(val mime: String, val samples: Int, val lastUs: Long)

    private fun tracks(uri: Uri): List<Track> {
        val x = MediaExtractor().apply { setDataSource(context, uri, null) }
        return (0 until x.trackCount).map { i ->
            x.selectTrack(i)
            x.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            var n = 0
            var last = 0L
            while (x.sampleTime >= 0) { n++; last = maxOf(last, x.sampleTime); x.advance() }
            x.unselectTrack(i)
            Track(x.getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!, n, last)
        }.also { x.release(); it.forEach { t -> Log.i(TAG, "Track ${t.mime}: ${t.samples} samples, ${t.lastUs / 1000} ms") } }
    }

    private fun film(): Film {
        assumeTrue("This camera does not film", main.films.isNotEmpty())
        val size = main.films.keys.minBy { it.height }
        // Where encoding is done in software, HEVC leaves no time for anything else. The time lapse has time enough.
        return Film(size, main.films.getValue(size).let { if (30 in it) 30 else it.first() }, if (emulated) Codec.AVC else Codec.HEVC)
    }

    @Test fun filmTwiceWithAPause() = runBlocking {
        start(Setup(Mode.VIDEO, film = film()))
        repeat(2) { round ->
            val reel = OneReel()
            engine.film(reel, 0)
            delay(FILM)
            if (round == 1) {
                engine.recorder!!.pause()
                delay(2000)
                engine.recorder!!.resume()
                delay(FILM)
            }
            assertTrue(engine.cut())
            reel.uris.forEach(roll::done)
            val t = tracks(reel.uris.single())
            assertTrue("No picture", t.any { it.mime.startsWith("video") && it.samples > 1 })
            val length = (if (round == 1) 2 else 1) * FILM
            for (track in t) assertTrue("${track.mime} runs ${track.lastUs / 1000} ms of $length", track.lastUs / 1000 in length / 4..length * 2 + 1500)
        }
    }

    @Test fun stillWhileFilming() = runBlocking {
        start(Setup(Mode.VIDEO, film = film().copy(sound = !emulated)))
        val reel = OneReel()
        engine.film(reel, 0)
        delay(FILM / 2)
        val shot = runCatching { engine.take(listOf(Frame()), 0, quick = true).shot(0) }
        delay(FILM / 2)
        assertTrue(engine.cut())
        assertTrue("${shot.exceptionOrNull()}", shot.getOrThrow().picture!!.size > 10_000)
    }

    @Test fun timeLapse() = runBlocking {
        start(Setup(Mode.LAPSE, film = film().copy(codec = Codec.HEVC)))
        val reel = OneReel()
        engine.film(reel, 0)
        repeat(12) { engine.lapseFrame(); delay(150) }
        assertTrue(engine.cut())
        val video = tracks(reel.uris.single()).single()
        assertTrue("${video.samples} frames", video.samples in 9..12)
        // A thirtieth of a second each, whenever they were taken.
        assertEquals((video.samples - 1) * 1000.0 / 30, video.lastUs / 1000.0, 5.0)
    }

    @Test fun slowMotion() = runBlocking {
        assumeTrue("This camera has no slow motion", main.slow.isNotEmpty())
        val (size, rates) = main.slow.entries.first()
        start(Setup(Mode.SLOW, film = Film(size, slowFps = rates.first())))
        val reel = OneReel()
        engine.film(reel, 0)
        delay(FILM)
        assertTrue(engine.cut())
        assertTrue(tracks(reel.uris.single()).single().samples > 10)
    }

    @Test fun scanningDeliversLight() = runBlocking {
        val seen = AtomicInteger()
        engine.onScan = { luma, w, h -> if (luma.size == w * h && luma.any { it.toInt() != 0 }) seen.incrementAndGet() }
        start(Setup(Mode.SCAN))
        withTimeout(WAIT) { while (seen.get() < 3) delay(50) }
    }

    @Test fun phoneModes() = runBlocking {
        val modes = engine.phoneModes(main)
        assumeTrue("This phone offers apps no modes of its own", modes.isNotEmpty())
        for (m in modes.filter { CameraEngine.extensionName(it) != null }) {
            engine.start(main, screen.texture, Setup(Mode.NIGHT, extension = m), Manner(), Controls())
            delay(200)
            withTimeout(WAIT) { engine.status.first { it is Status.Live || it is Status.Failed } }.let { assertTrue("$m: $it", it is Status.Live) }
            delay(2000)
            engine.take(listOf(Frame()), 0).shot(0).use { assertTrue(it.picture!!.size > 10_000) }
        }
    }

    /** A Moskva's frame on this phone: exposed at several distances in one go, measured, developed and filed. */
    @Test fun moskvaFrame() = runBlocking {
        assumeNotNull(main.limits)
        start(Setup(format = Format.JPEG), Controls(zoom = 1.2f), Manner(look = Look(Curve.STANDARD)))
        val base = engine.exposure()!!.first
        val sweep = Distances.SWEEP.map { it.toFloat() }.filter { it <= main.closestFocus }
        val taken = engine.take((listOf(0.5f, 0.5f) + sweep).map { Frame(base, it) }, 0, quick = true)
        val shots = List(taken.count) { taken.shot(it) }
        Log.i(TAG, "Asked for ${sweep}, the lens says ${shots.drop(2).map { it.focus }}")
        val print = Darkroom().develop(
            Darkroom.Plate(shots[1].picture!!, 0.5), shots.drop(2).mapIndexed { i, s -> Darkroom.Plate(s.picture!!, sweep[i].toDouble()) }, 95, 1,
        ) { Development(it, Negative.SIX_NINE, 3.5, 0.5, 0.0, Emulsion.FOTO_65, main.pupilMm) }
        val uri = roll.keepPrint(shots[1].picture!!, print, "TEST_${System.nanoTime()}", Finish(), mapOf(ExifInterface.TAG_F_NUMBER to "3.5"), shots[1].turn).also(made::add)
        val t = listed(uri)
        assertEquals(1.5, maxOf(t.width, t.height).toDouble() / minOf(t.width, t.height), 0.01)
        assertEquals(3.5, open(uri).use { ExifInterface(it) }.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0), 0.01)
    }

    /** A second on the Moskva's shutter, from many frames and with the lens told where to stand. */
    @Test fun moskvaLongExposure() = runBlocking {
        assumeNotNull(main.limits)
        start(Setup(format = Format.JPEG, stack = true))
        val e = engine.exposure()!!.first
        val one = engine.stack(StackPlan(0, Blend.AVERAGE, e, 0.3f, most = 1), 0, { false }) {}
        val long = engine.stack(StackPlan(1000, Blend.AVERAGE, e, 0.3f), 0, { false }) {}
        assertEquals(e.timeNs.toDouble(), one.about!!.shutterNs!!.toDouble(), e.timeNs * 0.1)
        assertTrue(one.picture!!.size > 1000 && long.picture!!.size > 1000)
        // One after another, as for measuring distance: each must be of its own focus.
        for (z in listOf(0.5f, 2f)) assertEquals(z, engine.stack(StackPlan(0, Blend.AVERAGE, e, z, most = 1), 0, { false }) {}.focus!!, 0.05f)
    }

    /** Leaving while a picture is on its way must neither lose it nor wedge the camera. */
    @Test fun changingLensMidPicture() = runBlocking {
        start(Setup(format = Format.RAW_JPEG))
        val exposed = engine.take(listOf(Frame()), 0)
        engine.start(engine.lenses.last(), screen.texture, Setup(format = Format.JPEG), Manner(), Controls())
        exposed.shot(0).use { s -> assertTrue(s.picture!!.size > 10_000); s.writeRaw?.let { w -> val f = File.createTempFile("raw", ".dng", context.cacheDir); f.outputStream().use(w); f.delete() } }
        withTimeout(WAIT) { engine.status.first { it is Status.Live && it.lens === engine.lenses.last() } }
        engine.take(listOf(Frame()), 0).shot(0).close()
    }

    private companion object {
        const val TAG = "EngineTest"
        // Generous: an emulator without hardware help is a very slow phone.
        const val WAIT = 180_000L
        const val SETTLE = 6000L
        const val FILM = 4000L
    }
}
