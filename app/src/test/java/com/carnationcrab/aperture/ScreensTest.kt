package com.carnationcrab.aperture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.ColorSpaceTransform
import android.util.Range
import android.util.Rational
import android.util.Size
import android.util.SizeF
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.carnationcrab.aperture.camera.Code
import com.carnationcrab.aperture.camera.Codec
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Face
import com.carnationcrab.aperture.camera.Film
import com.carnationcrab.aperture.camera.FilmSize
import com.carnationcrab.aperture.camera.Format
import com.carnationcrab.aperture.camera.Held
import com.carnationcrab.aperture.camera.Lens
import com.carnationcrab.aperture.camera.Levels
import com.carnationcrab.aperture.camera.Look
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Point
import com.carnationcrab.aperture.camera.Reading
import com.carnationcrab.aperture.camera.Status
import com.carnationcrab.aperture.camera.Telemetry
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Curve
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Negative
import com.carnationcrab.aperture.core.Pattern
import com.carnationcrab.aperture.data.Drive
import com.carnationcrab.aperture.data.DriveSettings
import com.carnationcrab.aperture.data.MoskvaSettings
import com.carnationcrab.aperture.data.Scope
import com.carnationcrab.aperture.data.Settings
import com.carnationcrab.aperture.data.Tools
import com.carnationcrab.aperture.ui.ApertureTheme
import com.carnationcrab.aperture.ui.Finder
import com.carnationcrab.aperture.ui.FinderActions
import com.carnationcrab.aperture.ui.Release
import com.carnationcrab.aperture.ui.SettingsScreen
import com.carnationcrab.aperture.ui.Tray
import com.carnationcrab.aperture.ui.Viewfinder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.StreamConfigurationMapBuilder

/** Every screen, over a made-up scene. With APERTURE_SHOTS=<folder> set, each is also saved as a picture. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w427dp-h952dp-xxhdpi", application = App::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private fun lens(mm: Int, focal: Float, f: Float, front: Boolean = false): Lens {
        val c = ShadowCameraCharacteristics.newCameraCharacteristics()
        shadowOf(c).apply {
            set(CameraCharacteristics.LENS_FACING, if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK)
            set(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE, 10f)
            set(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, intArrayOf(0, 1, 2, 3))
            set(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE, Range(20_000L, 16_000_000_000L))
            set(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE, Range(21, 10733))
            set(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP, Rational(1, 6))
            set(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE, Range(-24, 24))
            set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
            set(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS, floatArrayOf(focal))
            set(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES, floatArrayOf(f))
            set(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE, SizeF(9.79f, 7.37f))
            set(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION, 2)
            set(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS, 64)
            set(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES, intArrayOf(0, 1, 2))
            set(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1, 21)
            set(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1, matrix(98, -34, -13, -44, 131, 13, -9, 24, 56))
            set(CameraCharacteristics.SENSOR_FORWARD_MATRIX1, matrix(64, 17, 15, 24, 72, 4, 0, -21, 103))
            val sizes = StreamConfigurationMapBuilder.newBuilder()
            // 0x21 is what the hardware calls a JPEG.
            for (format in listOf(0x21, ImageFormat.RAW_SENSOR, ImageFormat.YUV_420_888)) sizes.addOutputSize(format, Size(4080, 3072))
            set(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP, sizes.build())
        }
        return Lens("0", "2", c, c, mm)
    }

    private fun matrix(vararg hundredths: Int) = ColorSpaceTransform(Array(9) { Rational(hundredths[it], 100) })

    private fun scene(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val sea = h * 0.58f
        p.shader = LinearGradient(0f, 0f, 0f, sea, intArrayOf(0xFF1D2F4A.toInt(), 0xFF6F7E93.toInt(), 0xFFF0B488.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), sea, p)
        p.shader = RadialGradient(w * 0.68f, sea * 0.9f, w * 0.42f, intArrayOf(0xCCFFE9C4.toInt(), 0x00FFE9C4), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), sea, p)
        p.shader = LinearGradient(0f, sea, 0f, h.toFloat(), 0xFFB98A72.toInt(), 0xFF17212E.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, sea, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = 0xFF11161D.toInt()
        // A pier and a lamp.
        for (i in 0..5) c.drawRect(w * (0.06f + i * 0.11f), sea - h * 0.012f, w * (0.075f + i * 0.11f), sea + h * (0.12f - i * 0.013f), p)
        c.drawRect(0f, sea - h * 0.02f, w * 0.66f, sea - h * 0.008f, p)
        c.drawRect(w * 0.615f, sea - h * 0.2f, w * 0.625f, sea, p)
        c.drawCircle(w * 0.62f, sea - h * 0.205f, w * 0.018f, p.apply { color = Color.WHITE })
        return b
    }

    private val lenses by lazy { listOf(lens(13, 2f, 1.7f), lens(25, 6.9f, 1.68f), lens(50, 6.9f, 1.68f), lens(113, 18f, 2.8f), lens(20, 2.7f, 2.2f, true)) }

    /** As the finder shows it on [film], but for the dark corners. */
    private fun printed(b: Bitmap, film: Emulsion) {
        val table = film.finder(0.0)
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (x in row.indices) {
                val c = listOf(Color.red(row[x]), Color.green(row[x]), Color.blue(row[x]))
                val v = if (film.colour) c else Math.pow((0..2).sumOf { Math.pow(c[it] / 255.0, 2.2) * film.sees[it] }, 1 / 2.2).let { m -> List(3) { (m * 255).toInt() } }
                row[x] = Color.rgb(table[v[0] * 4].toInt() and 255, table[v[1] * 4 + 1].toInt() and 255, table[v[2] * 4 + 2].toInt() and 255)
            }
            b.setPixels(row, 0, b.width, 0, y, b.width, 1)
        }
    }

    private class Heard : FinderActions {
        val said = mutableListOf<String>()
        var controls = Controls()
        override fun controls(change: (Controls) -> Controls) { controls = change(controls) }
        val set = mutableListOf<Settings>()
        var settings = Settings()
        override fun setting(change: (Settings) -> Settings) { set += change(settings) }
        override fun press() { said += "press" }
        override fun lift() { said += "lift" }
        override fun mode(mode: Mode) { said += mode.name }
        override fun remember(i: Int) { said += "remember $i" }
    }

    private fun finder(
        name: String, settings: Settings = Settings(), controls: Controls = Controls(), tray: Tray? = null, status: Status? = null, release: Release = Release.Ready,
        telemetry: Telemetry = Telemetry(8_000_000, 64, 0.4f, 5200, 0.4, true), held: Held = Held(1.6f, 0, 3f), notice: String? = null, code: Code? = null, night: List<Int> = listOf(4), saving: Int = 0,
    ): Heard {
        val heard = Heard().also { it.controls = controls; it.settings = settings }
        val film = settings.mode.films
        val picture = if (film) scene(720, 1280) else scene(960, 1280).also { if (settings.mode == Mode.MOSKVA) printed(it, settings.moskva.film) }
        val small = Bitmap.createScaledBitmap(picture, Reading.WIDTH, Reading.HEIGHT, true)
        val bytes = ByteArray(Reading.WIDTH * Reading.HEIGHT * 4)
        val bins = Array(3) { IntArray(Reading.BINS) }
        for (y in 0 until Reading.HEIGHT) for (x in 0 until Reading.WIDTH) {
            val c = small.getPixel(x, y)
            listOf(Color.red(c), Color.green(c), Color.blue(c)).forEachIndexed { i, v -> bytes[(y * Reading.WIDTH + x) * 4 + i] = v.toByte(); bins[i][v / 4]++ }
        }
        val reading = Reading(bins[0], bins[1], bins[2], bytes)
        val f = Finder(
            settings, controls, lenses, lenses[1], status ?: Status.Live(lenses[1], true, settings.format, settings.film.takeIf { film }), release, null, saving, notice, code, night,
            { telemetry }, { reading }, { held }, { Levels(0.32f, 0.21f) }, { 73_000_000 },
        )
        compose.setContent { ApertureTheme { Viewfinder(f, heard, tray) { m -> Image(picture.asImageBitmap(), null, m, contentScale = ContentScale.Crop) } } }
        compose.waitForIdle()
        Shots.save(name)
        return heard
    }

    @Test fun automatic() {
        val heard = finder("photo")
        compose.onNodeWithContentDescription("Take a photo").performTouchInput { click() }
        assertEquals(listOf("press", "lift"), heard.said)
        compose.onNodeWithContentDescription("ISO, 64, automatic").performClick()
        compose.onNodeWithContentDescription("ISO").assertIsDisplayed()
        compose.onNodeWithText("Video").performClick()
        assertEquals("VIDEO", heard.said.last())
    }

    @Test fun `M takes over what the camera chose, and P gives it back`() {
        val heard = finder("photo-p")
        compose.onNodeWithContentDescription("Automatic exposure. Take over by hand").performClick()
        assertEquals(8_000_000L to 64, heard.controls.shutterNs to heard.controls.iso)
    }

    @Test fun manual() { finder("manual", controls = Controls(shutterNs = 2_000_000, iso = 100, kelvin = 5600), tray = Tray.SHUTTER, telemetry = Telemetry(2_000_000, 100, 0.4f, 5600, -1.3)) }
    @Test fun focus() { finder("focus", controls = Controls(focus = 0.6f), tray = Tray.FOCUS) }
    @Test fun white() { finder("white", controls = Controls(kelvin = 6500, tint = 0), tray = Tray.WHITE) }
    @Test fun evOnTheSide() { finder("landscape", controls = Controls(ev = -2 / 3.0, point = Point(0.64f, 0.42f), meterPoint = Point(0.7f, 0.55f)), tray = Tray.EV, held = Held(88f, 90, 0f), telemetry = Telemetry(8_000_000, 64, 0.4f, 5200, 0.4, true, faces = listOf(Face(0.1f, 0.1f, 0.2f, 0.2f)))) }
    @Test fun bracket() { finder("bracket", Settings(drive = DriveSettings(Drive.BRACKET)), tray = Tray.DRIVE) }
    @Test fun long() { finder("long", Settings(drive = DriveSettings(Drive.LONG), aspect = Aspect.PANORAMA), Controls(shutterNs = 500_000_000), Tray.DRIVE, release = Release.Gathering(14, 0.6f)) }
    @Test fun tools() {
        val heard = finder("tools", Settings(tools = Tools(scope = Scope.WAVEFORM, zebra = 95), pattern = Pattern.HIGHLIGHT), tray = Tray.TOOLS, saving = 2)
        compose.onNodeWithContentDescription("Preset C2, empty").performTouchInput { longClick() }
        assertEquals("remember 1", heard.said.last())
    }
    @Test fun look() { finder("look", Settings(look = Look(Curve.STANDARD, contrast = 2, saturation = -3)), tray = Tray.LOOK) }
    @Test fun format() { finder("format", Settings(aspect = Aspect.THREE_TWO, format = Format.JPEG), tray = Tray.FORMAT) }
    @Test fun video() { finder("video", Settings(mode = Mode.VIDEO, film = Film(fps = 24, codec = Codec.HEVC), angle = true), Controls(shutterNs = 20_833_333, iso = 100), Tray.SOUND) }
    @Test fun `the read-outs say what is really filmed`() {
        val s = Settings(mode = Mode.VIDEO, film = Film(fps = 60))
        finder("less", s, Controls(shutterNs = 50_000_000), status = Status.Live(lenses[1], true, Format.JPEG, Film(FilmSize.HD, 30)))
        compose.onNodeWithContentDescription("Film, 720 30").assertIsDisplayed()
        // A twentieth of a second does not fit in a thirtieth.
        compose.onNodeWithContentDescription("Shutter speed, 1/30").assertIsDisplayed()
    }

    @Test fun filming() {
        finder("filming", Settings(mode = Mode.VIDEO), release = Release.Filming())
        compose.onNodeWithContentDescription("Stop").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }
    @Test fun scan() { finder("scan", Settings(mode = Mode.SCAN), code = Code("https://grapheneos.org/usage", "QR CODE")) }

    @Test fun failed() {
        finder("failed", status = Status.Failed(Status.Reason.DISABLED), notice = "The camera could not take that. The camera stopped.")
        compose.onNodeWithContentDescription("Take a photo").assertIsNotEnabled()
        compose.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test fun `holding the picture locks it, touching the mark lifts it`() {
        val heard = finder("lock", controls = Controls(point = Point(0.5f, 0.5f)))
        val picture = compose.onNodeWithContentDescription("Viewfinder. Touch to focus and meter, hold to lock")
        picture.performTouchInput { longClick(percentOffset(0.2f, 0.3f)) }
        assertTrue(heard.controls.exposureLocked && heard.controls.focusLocked)
        assertEquals(0.2f, heard.controls.point!!.x, 0.01f)
        picture.performTouchInput { click(percentOffset(0.8f, 0.3f)) }
        assertFalse(heard.controls.exposureLocked)
        assertEquals(0.8f, heard.controls.point!!.x, 0.01f)
    }

    private val sunny = Telemetry(1_000_000, 50, 0.4f, 5200, focused = true)

    @Test fun moskva() {
        val heard = finder("moskva", Settings(mode = Mode.MOSKVA), Controls(point = Point(0.62f, 0.36f)), telemetry = sunny)
        compose.onNodeWithContentDescription("Take a photo").performTouchInput { click() }
        assertEquals("nothing to wind or cock", listOf("press", "lift"), heard.said)
        compose.onNodeWithContentDescription("Foto-250").performClick()
        assertEquals(Emulsion.FOTO_250, heard.set.last().moskva.film)
        compose.onNodeWithContentDescription("Pictures").assertIsDisplayed()
    }

    @Test fun `a wrong exposure by hand comes with a better one`() {
        val heard = finder("moskva-hand", Settings(mode = Mode.MOSKVA, moskva = MoskvaSettings(iris = 4.0, time = 0.02, negative = Negative.SIX_SIX)), tray = Tray.IRIS, telemetry = Telemetry(8_000_000, 400, 0.5f, 5200))
        compose.onNodeWithText("Use 1/", substring = true).performClick()
        assertTrue(heard.set.last().moskva.let { it.iris == 4.0 && it.time != 0.02 })
        compose.onNodeWithContentDescription("Everything automatic").performClick()
        assertEquals(null to null, heard.set.last().moskva.let { it.iris to it.time })
    }

    @Test fun moskvaFilm() { finder("moskva-film", Settings(mode = Mode.MOSKVA, moskva = MoskvaSettings(film = Emulsion.COLOUR_32)), tray = Tray.ROLL, telemetry = sunny) }
    @Test fun moskvaTime() { finder("moskva-time", Settings(mode = Mode.MOSKVA, moskva = MoskvaSettings(time = 4.0)), tray = Tray.TIME, telemetry = Telemetry(60_000_000, 800, 0.1f, 3200)) }

    @Test fun `modes that cannot be used are not offered`() {
        finder("no-night", night = emptyList())
        compose.onNodeWithText("Photo").assertIsSelected()
        compose.onNodeWithText("Night").assertDoesNotExist()
        compose.onNodeWithText("Slow").assertDoesNotExist()
    }

    @Test fun settings() {
        compose.setContent { ApertureTheme { SettingsScreen(Settings(artist = "", highestAutoIso = 1600), { "report" }, {}, {}, {}) } }
        compose.waitForIdle()
        Shots.save("settings")
        compose.onNodeWithText("Highest automatic ISO").assertIsDisplayed()
    }
}
