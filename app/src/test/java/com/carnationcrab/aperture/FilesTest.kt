package com.carnationcrab.aperture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.carnationcrab.aperture.camera.About
import com.carnationcrab.aperture.camera.Codec
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Film
import com.carnationcrab.aperture.camera.FilmSize
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Point
import com.carnationcrab.aperture.camera.Scanner
import com.carnationcrab.aperture.camera.Shot
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Negative
import com.carnationcrab.aperture.data.Drive
import com.carnationcrab.aperture.data.DriveSettings
import com.carnationcrab.aperture.data.Finish
import com.carnationcrab.aperture.data.MoskvaSettings
import com.carnationcrab.aperture.data.Prefs
import com.carnationcrab.aperture.data.Roll
import com.carnationcrab.aperture.data.Settings
import com.carnationcrab.aperture.data.Taken
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = App::class)
class FilesTest {
    /** Grey, with a red middle and the marks of a camera. */
    private fun jpeg(w: Int = 400, h: Int = 300): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        for (x in w / 2 - 10 until w / 2 + 10) for (y in h / 2 - 10 until h / 2 + 10) b.setPixel(x, y, Color.RED)
        val file = File.createTempFile("input", ".jpg")
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}")
            setAttribute(ExifInterface.TAG_EXPOSURE_TIME, "0.02")
            setAttribute(ExifInterface.TAG_MODEL, "Pixel 9 Pro")
            setLatLong(51.5, -0.25)
            saveAttributes()
        }
        return file.readBytes()
    }

    private fun shot(bytes: ByteArray, mime: String = "image/jpeg", turn: Int? = null, about: About? = null) = Shot(0, bytes, mime, null, turn, about)

    @Test fun `a picture nobody asked to change is not touched`() {
        val j = jpeg()
        assertSame(j, Roll.finished(j, shot(j), Finish()))
        assertSame("HEIC cannot be rewritten", j, Roll.finished(j, shot(j, "image/heic"), Finish(Aspect.SQUARE, artist = "A")))
    }

    @Test fun `cropping keeps the middle and what the camera wrote`() {
        val j = jpeg()
        val out = Roll.finished(j, shot(j), Finish(Aspect.SQUARE, 95, "A. Name", "\u00A9 A. Name"))
        val b = BitmapFactory.decodeByteArray(out, 0, out.size)
        assertEquals(300 to 300, b.width to b.height)
        assertTrue(Color.red(b.getPixel(150, 150)) > 200 && Color.green(b.getPixel(150, 150)) < 80)
        val e = ExifInterface(out.inputStream())
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertEquals(0.02, e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0), 1e-4)
        assertEquals("Pixel 9 Pro", e.getAttribute(ExifInterface.TAG_MODEL))
        assertEquals("A. Name", e.getAttribute(ExifInterface.TAG_ARTIST))
        assertEquals(51.5, e.latLong!![0], 1e-3)
    }

    @Test fun `monochrome is monochrome whatever the camera did`() {
        val j = jpeg()
        val out = Roll.finished(j, shot(j), Finish(mono = true))
        val p = BitmapFactory.decodeByteArray(out, 0, out.size).getPixel(200, 150)
        assertTrue("${Integer.toHexString(p)}", kotlin.math.abs(Color.red(p) - Color.blue(p)) < 6)
        assertEquals("Pixel 9 Pro", ExifInterface(out.inputStream()).getAttribute(ExifInterface.TAG_MODEL))
        assertSame("already grey", out, Roll.finished(out, shot(out), Finish(mono = true)))
    }

    @Test fun `a picture made here says how`() {
        val bare = ByteArrayOutputStream().also { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val e = ExifInterface(Roll.finished(bare, shot(bare, turn = 90, about = About(10_000_000_000, 50, 1.68, 6.9f, 25)), Finish()).inputStream())
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertEquals(10.0, e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0), 0.01)
        assertEquals(50, e.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0))
        assertEquals(6.9, e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0), 0.01)
        assertNotNull(e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
    }

    @Test fun `a RAW and its picture are one`() {
        fun t(name: String, mime: String, at: Long) = Taken(name, Uri.parse("content://x/$name"), mime, null, at, 1, 1, 10)
        val all = Roll.pair(listOf(t("AP_1.jpg", "image/jpeg", 1), t("AP_1.dng", Taken.DNG, 2), t("AP_2.dng", Taken.DNG, 3), t("AP_3.mp4", "video/mp4", 4)))
        assertEquals(listOf("AP_3.mp4", "AP_2.dng", "AP_1.jpg"), all.map { it.name })
        assertEquals("content://x/AP_1.dng", all.last().raw.toString())
        assertEquals(20, all.last().bytes)
        assertEquals(2, all.last().all.size)
    }

    @Test fun `codes are read, light on dark too`() {
        val m = QRCodeWriter().encode("https://grapheneos.org", BarcodeFormat.QR_CODE, 300, 300)
        for (inverted in listOf(false, true)) {
            val luma = ByteArray(300 * 300) { i -> if (m[i % 300, i / 300] != inverted) 0 else 255.toByte() }
            val s = Scanner {}
            val found = (1..3).firstNotNullOfOrNull { s.read(luma, 300, 300) }
            assertEquals("https://grapheneos.org", found?.text)
        }
        assertNull(Scanner {}.read(ByteArray(300 * 300) { 90 }, 300, 300))
    }

    @Test fun `settings come back as they were`() = runBlocking {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<App>())
        val s = Settings(mode = Mode.VIDEO, controls = Controls(shutterNs = 1000, kelvin = 5000), drive = DriveSettings(Drive.BRACKET, bracketStep = 2 / 3.0), highestAutoIso = 800)
        prefs.save(s)
        assertEquals(s, prefs.current())
    }

    @Test fun `a preset recalls the way of working and nothing of the moment`() {
        val then = Settings(controls = Controls(iso = 100, point = Point(0.1f, 0.1f), exposureLocked = true), aspect = Aspect.SQUARE, artist = "Before")
        val now = Settings(mode = Mode.SCAN, artist = "After").with(then.preset())
        assertEquals(Controls(iso = 100), now.controls)
        assertEquals(Aspect.SQUARE to Mode.PHOTO, now.aspect to now.mode)
        assertEquals("After", now.artist)
    }

    @Test fun `a roll runs out, and nothing is exposed twice`() {
        var m = MoskvaSettings()
        assertFalse("nothing wound yet", m.wound)
        repeat(8) { i ->
            m = m.wind().cock()
            assertEquals(i + 1, m.frame)
            assertEquals("winding stops at the frame", m, m.wind())
            m = m.released()
            assertFalse(m.wound || m.cocked)
        }
        assertTrue(m.finished)
        assertEquals("no ninth", m, m.wind())
        val next = m.load(Emulsion.FOTO_130, Negative.SIX_SIX)
        assertEquals(0 to 12, next.frame to next.negative.frames)
        val ready = next.copy(ready = true).wind().cock().released()
        assertTrue("by itself", ready.wound && ready.cocked && ready.frame == 2)
    }

    @Test fun `a print says it is one`() {
        val j = jpeg()
        val out = Roll.described(j, Roll.finished(j, shot(j), Finish(Aspect.SQUARE)), Finish(artist = "A. Name"), mapOf(ExifInterface.TAG_F_NUMBER to "5.6", ExifInterface.TAG_LENS_MODEL to "Industar-24"), null)
        val e = ExifInterface(out.inputStream())
        assertEquals(5.6, e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0), 0.01)
        assertEquals("Industar-24", e.getAttribute(ExifInterface.TAG_LENS_MODEL))
        assertEquals("the phone it was really taken with", "Pixel 9 Pro", e.getAttribute(ExifInterface.TAG_MODEL))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertEquals("A. Name", e.getAttribute(ExifInterface.TAG_ARTIST))
    }

    @Test fun `data rates are sensible`() {
        assertEquals(72, Film().bitRate(FilmSize.UHD, 30) / 1_000_000)
        assertTrue(Film(codec = Codec.AVC).bitRate(FilmSize.UHD, 30) > Film().bitRate(FilmSize.UHD, 30))
        assertTrue(Film(quality = 3f).bitRate(FilmSize.UHD, 60) <= 240_000_000)
    }
}
