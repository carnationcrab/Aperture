package com.carnationcrab.aperture.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class MoskvaTest {
    @Test fun `the frame and the lens give the field the factory states`() {
        val field = 2 * Math.toDegrees(kotlin.math.atan(Negative.SIX_NINE.halfDiagonalMm / Moskva.FOCAL_MM))
        assertEquals(52.0, field, 1.0)
        // 45 mm on full frame: 1.7 times into a phone's 25 mm lens.
        assertEquals(1.73, Moskva.zoom(25, Negative.SIX_NINE), 0.02)
        assertTrue(Moskva.zoom(25, Negative.SIX_SIX) > Moskva.zoom(25, Negative.SIX_NINE))
    }

    @Test fun `depth of field is the manual's own`() {
        // "At 8 m and 1:16, sharp from 3.9 m to infinity."
        val (near, far) = Moskva.glass(16.0, Negative.SIX_NINE).depth(1 / 8f)
        assertEquals(3.9, near, 0.4)
        assertTrue("$far", far.isInfinite() || far > 100)
        // At f/4 about 6 to 11 m.
        val (n, f) = Moskva.glass(4.0, Negative.SIX_NINE).depth(1 / 8f)
        assertEquals(6.0, n, 0.5)
        assertEquals(11.0, f, 1.0)
        // Its snapshot setting, between f/11 and f/16 and between 8 and 15 m: from 4.5 m to infinity.
        val (snap, end) = Moskva.glass(13.3, Negative.SIX_NINE).depth(1 / 11f)
        assertEquals(4.5, snap, 0.6)
        assertTrue("$end", end > 60)
    }

    @Test fun `what is left to the meter comes out right, and only two settings by hand can be wrong`() {
        for (light in listOf(3.0, 8.0, 12.0, 15.0)) {
            val iso = Emulsion.FOTO_65.iso
            for (e in listOf(Moskva.expose(light, iso, null, null), Moskva.expose(light, iso, 8.0, null))) {
                assertEquals(0.0, e.error, 1e-9)
                assertEquals("and truly so", 0.0, Moskva.error(light, e.stop, e.seconds, iso), 1e-6)
            }
            assertEquals("$light", 0.0, Moskva.expose(light, iso, null, 0.01).error, 1e-9)
        }
        assertEquals("sunny sixteen", 16.0, Moskva.expose(15.0, 80, null, null).stop, 0.5)
        assertEquals("a dim room", 3.5, Moskva.expose(5.0, 80, null, null).stop, 0.0)
        val wrong = Moskva.expose(15.0, 80, 3.5, 0.1)
        assertTrue(wrong.error > 5)
        val better = Moskva.suggest(12.0, 80, 5.6)
        assertTrue("the suggestion helps", abs(Moskva.expose(12.0, 80, 5.6, better).error) < 0.8)
        assertEquals(Moskva.speeds.size, Moskva.speeds.toSet().size)
    }

    @Test fun `sunny sixteen`() {
        // Bright sun is 15: 1/100 at f/16 on film of ISO 100 is right, but for the glass.
        assertEquals(0.0, Moskva.error(14.65, 16.0, 0.01, 100), 0.2)
        assertEquals(2.0, Moskva.error(14.65, 8.0, 0.01, 100), 0.2)
    }

    @Test fun `wide open the corners go dark and soft`() {
        val wide = Moskva.Lens(3.5)
        val small = Moskva.Lens(11.0)
        val corner = Negative.SIX_NINE.halfDiagonalMm
        assertEquals(1.0, wide.light(0.0), 1e-9)
        assertTrue(log2(wide.light(corner)) in -2.0..-1.3)
        assertTrue(log2(small.light(corner)) in -0.8..-0.4)
        assertEquals(23.0, wide.lines(0.0), 0.2)
        assertEquals(13.0, wide.lines(corner), 0.2)
        assertTrue(small.lines(corner) > wide.lines(corner) * 1.8)
        assertTrue("diffraction", Moskva.Lens(32.0).lines(0.0) < small.lines(0.0))
    }

    @Test fun `film keeps grey grey, and only ever gets lighter with light`() {
        for (e in Emulsion.entries) for (c in 0..2) {
            assertEquals("${e.label} $c", 0.18, e.seen(0.18, channel = c), 0.004)
            var before = -1.0
            for (i in 0..120) e.seen(0.18, i / 10.0 - 6, c).let { assertTrue(e.label, it >= before); before = it }
            assertTrue("white", e.seen(1.0, channel = c) > 0.6)
            assertTrue("black", e.seen(0.002, channel = c) < 0.02)
        }
        val e = Emulsion.FOTO_65
        assertTrue(e.seen(0.18, 1.0) > 0.28 && e.seen(0.18, -1.0) < 0.11)
        assertTrue(Emulsion.FOTO_32.seen(0.5) > Emulsion.FOTO_250.seen(0.5))
        val finder = e.finder(0.0)
        // The finder shows what the print will be: a grey of 118 stays one.
        assertEquals(118.0, (finder[118 * 4 + 1].toInt() and 255).toDouble(), 3.0)
        assertTrue((e.finder(-2.0)[118 * 4 + 1].toInt() and 255) < 70)
        val t = e.table(256)
        assertEquals(256 * 6, t.size)
        assertTrue(t.all { it.isFinite() && it in 0f..3f })
    }

    @Test fun `grain grows with speed`() {
        val pixel = 84.0 / 4080
        val n = Emulsion.entries.filter { !it.colour }.map { Emulsion.noise(it.granularity, pixel) }
        assertEquals(n.sorted(), n)
        assertTrue("$n", n.all { it in 0.01..0.05 })
    }

    @Test fun `far down the phone blurs as much as the Moskva`() {
        fun at(stop: Double) = Development(4080, Negative.SIX_NINE, stop, 0.5, 0.0, Emulsion.FOTO_65, 6.9 / 1.68)
        assertTrue(at(3.5).needsDistance && at(11.0).needsDistance)
        assertFalse(at(32.0).needsDistance)
        // Focused at 2 m, a far background: 105/3.5 mm of glass, half a dioptre out, on 105 mm: 1.6 mm on the negative.
        assertEquals(1.575 / at(3.5).pixelMm, at(3.5).blur / 2, 0.5)
        // DARKROOM=<file> writes the figures out, for trying the shader outside a phone.
        System.getenv("DARKROOM")?.let { f ->
            java.io.File(f).writeText(Emulsion.entries.joinToString(",\n", "{", "}") { e -> "\"${e.name}\":{\"sees\":${e.sees.toList()},\"mono\":${!e.colour},\"granularity\":${e.granularity},\"table\":${e.table(256).toList()}}" })
        }
    }

    // --- Distances from focus --------------------------------------------------------------------------------

    private val w = 640
    private val h = 480

    /** A busy scene: a figure at 0.6 dioptres before a wall at 0.1, and an empty sky above. */
    private fun depth(x: Int, y: Int) = if (hypot(x - 320.0, y - 300.0) < 110) 0.6 else 0.1
    private val texture = Random(4).let { r -> FloatArray((w + 40) * (h + 40)) { i -> if (i / (w + 40) < 110) 200f else 60 + r.nextFloat() * 140 } }

    private fun shoot(focus: Double, dx: Int, dy: Int, noise: Random): ByteArray = ByteArray(w * h).also { out ->
        for (y in 0 until h) for (x in 0 until w) {
            // Six pixels of blur for a dioptre: a phone's lens at half size.
            val r = (abs(depth(x, y) - focus) * 6)
            var s = 0f
            var n = 0f
            val reach = kotlin.math.ceil(r).toInt()
            for (j in -reach..reach) for (i in -reach..reach) {
                val k = (r + 0.5 - hypot(i.toDouble(), j.toDouble())).coerceIn(0.0, 1.0).toFloat()
                s += k * texture[(y + 20 + j + dy) * (w + 40) + x + 20 + i + dx]
                n += k
            }
            out[y * w + x] = (s / n + (noise.nextFloat() - 0.5f) * 5).roundToInt().coerceIn(0, 255).toByte()
        }
    }

    @Test fun `a sweep of the lens finds what is near and what is far`() {
        val hand = Random(9)
        val sweep = Distances.SWEEP.filter { it < 1.4 }.map { Sweep(it, shoot(it, hand.nextInt(-3, 4), hand.nextInt(-3, 4), hand)) }
        val r = Distances.measure(sweep, w, h)
        fun at(x: Int, y: Int) = r.dioptres[y / 8 * r.width + x / 8].toDouble()
        assertEquals("figure", 0.6, at(320, 300), 0.12)
        assertEquals("figure, off its middle", 0.6, at(370, 340), 0.12)
        for ((x, y) in listOf(60 to 200, 580 to 420, 100 to 440)) assertEquals("wall", 0.1, at(x, y), 0.1)
        assertTrue("the sky takes after what is under it: ${at(320, 20)}", at(60, 20) < 0.3)
        assertTrue("${r.known}", r.known in 0.5f..0.95f)
    }

    @Test fun `the sweep goes round the subject and stays within the lens`() {
        assertEquals(Distances.SWEEP, Distances.sweep(0.4, 10.0))
        for (focus in listOf(1.5, 4.0, 8.0, 10.0)) {
            val s = Distances.sweep(focus, 10.0)
            assertTrue("$s", s.size >= 5 && s == s.sorted() && s.all { it in 0.0..10.0 } && s.toSet().size == s.size)
            assertTrue("something behind it, and in front if there is room", s.any { it in focus * 0.7..focus * 0.9 } && (focus == 10.0 || s.any { it > focus }))
        }
        assertTrue(Distances.sweep(0.0, 1.0).all { it <= 1 })
    }

    @Test fun `nothing to measure is one flat distance, not noise`() {
        val r = Random(1)
        val sweep = listOf(0.0, 0.3, 0.8).map { Sweep(it, ByteArray(w * h) { (128 + r.nextInt(-2, 3)).toByte() }) }
        val out = Distances.measure(sweep, w, h)
        assertTrue("${out.known}", out.known < 0.02f)
        assertTrue(out.dioptres.max() - out.dioptres.min() < 0.35f)
    }
}
