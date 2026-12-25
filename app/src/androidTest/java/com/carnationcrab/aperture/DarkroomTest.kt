package com.carnationcrab.aperture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carnationcrab.aperture.camera.Darkroom
import com.carnationcrab.aperture.core.Development
import com.carnationcrab.aperture.core.Distances
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Negative
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** The darkroom on this phone's own graphics, with a scene whose distances are known. */
@RunWith(AndroidJUnit4::class)
class DarkroomTest {
    private val w = 1200
    private val h = 900
    private val speckle: Bitmap by lazy {
        val r = Random(3)
        val small = Bitmap.createBitmap(IntArray(w / 3 * (h / 3)) { (70 + r.nextInt(130)).let { v -> Color.rgb(v, v, v) } }, w / 3, h / 3, Bitmap.Config.ARGB_8888)
        Bitmap.createScaledBitmap(small, w, h, false)
    }

    /** Something at 2 m on the left, a wall 20 m away on the right, both speckled, as a phone focused at [focus] sees them. */
    private fun seen(focus: Double): ByteArray = made.getOrPut(focus) {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        for ((from, distance) in listOf(0 to 0.5, w / 2 to 0.05)) {
            // Shrunk and grown again, which blurs well enough.
            val less = 1 + abs(distance - focus) * 9
            val half = Bitmap.createBitmap(speckle, from, 0, w / 2, h)
            val soft = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(half, (w / 2 / less).toInt(), (h / less).toInt(), true), w / 2, h, true)
            canvas.drawBitmap(soft, from.toFloat(), 0f, null)
        }
        ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 97, it) }.toByteArray()
    }

    private val made = HashMap<Double, ByteArray>()
    private val sweep by lazy { Distances.SWEEP.filter { it < 1 }.map { Darkroom.Plate(seen(it), it) } }

    private fun print(stop: Double, focus: Double, stops: Double = 0.0, film: Emulsion = Emulsion.FOTO_32): Bitmap =
        Darkroom().develop(Darkroom.Plate(seen(focus), focus), sweep, 95, 1) { Development(it, Negative.SIX_NINE, stop, focus, stops, film, 4.1) }
            .let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    /** Contrast between neighbours three pixels apart in the middle of one half. */
    private fun detail(b: Bitmap, left: Boolean): Double {
        var sum = 0.0
        var n = 0
        val from = if (left) b.width / 8 else b.width * 5 / 8
        for (y in b.height / 3 until b.height * 2 / 3) for (x in from until from + b.width / 4) { sum += abs(Color.green(b.getPixel(x, y)) - Color.green(b.getPixel(x + 3, y))); n++ }
        return sum / n
    }

    private fun tone(b: Bitmap) = (0 until 400).map { Color.green(b.getPixel(b.width * 3 / 8 + it % 20 * 12, b.height * 3 / 8 + it / 20 * 8)) }.average()

    @Test fun focusFallsWhereTheRingStands() {
        val near = print(3.5, 0.5)
        assertEquals(3 to 2, near.width / (near.height / 2) to 2)
        assertTrue("near: ${detail(near, true)} against ${detail(near, false)}", detail(near, true) > detail(near, false) * 1.7)
        val far = print(3.5, 0.05)
        assertTrue("far: ${detail(far, false)} against ${detail(far, true)}", detail(far, false) > detail(far, true) * 1.7)
    }

    @Test fun exposureAndFilmShow() {
        val right = tone(print(16.0, 0.05))
        val under = tone(print(16.0, 0.05, stops = -2.0))
        val over = tone(print(16.0, 0.05, stops = 2.0))
        assertTrue("$under $right $over", under < right - 25 && over > right + 25)
        val b = print(16.0, 0.05, film = Emulsion.FOTO_250)
        for (i in 0 until 200) b.getPixel(100 + i * 4, 300).let { assertTrue(abs(Color.red(it) - Color.blue(it)) < 8) }
    }
}
