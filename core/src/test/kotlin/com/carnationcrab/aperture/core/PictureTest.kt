package com.carnationcrab.aperture.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class PictureTest {
    @Test fun `crops are centred, even and the right shape either way up`() {
        for (a in Aspect.entries) for ((w, h) in listOf(4080 to 3072, 3072 to 4080, 1920 to 1080)) {
            val (left, top, cw, ch) = a.crop(w, h)
            assertTrue(left >= 0 && top >= 0 && left + cw <= w && top + ch <= h)
            assertTrue(left % 2 == 0 && top % 2 == 0)
            a.ratio?.let { assertEquals(it, maxOf(cw, ch).toDouble() / minOf(cw, ch), 0.01) }
            if (a.ratio != null && a.ratio != 1.0) assertEquals("lies the way the picture does", w > h, cw > ch)
        }
        assertArrayEquals(intArrayOf(0, 0, 4080, 3072), Aspect.FULL.crop(4080, 3072))
    }

    private fun plane(rowStride: Int, pixelStride: Int, wide: Boolean, vararg v: Int): ByteBuffer {
        val w = 3
        val b = ByteBuffer.allocateDirect(rowStride * (v.size / w)).order(ByteOrder.nativeOrder())
        v.forEachIndexed { i, s -> val at = i / w * rowStride + i % w * pixelStride; if (wide) b.putShort(at, s.toShort()) else b.put(at, s.toByte()) }
        return b
    }

    private fun Stack.shorts() = wide().asShortBuffer().let { b -> List(b.remaining()) { b.get(it).toInt() and 0xffff } }

    @Test fun `frames average or keep the brightest`() {
        val a = intArrayOf(100, 200, 60000, 0, 5, 64)
        val b = intArrayOf(300, 100, 65000, 1, 6, 1023)
        val average = Stack(3, 2, true, Blend.AVERAGE)
        val lighten = Stack(3, 2, true, Blend.LIGHTEN)
        for (s in listOf(average, lighten)) for (v in listOf(a, b)) s.add(plane(10, 2, true, *v), 10, 2)
        assertEquals(listOf(200, 150, 62500, 1, 6, 544), average.shorts())
        assertEquals(listOf(300, 200, 65000, 1, 6, 1023), lighten.shorts())
    }

    @Test fun `bytes with gaps between them`() {
        val s = Stack(3, 2, false, Blend.AVERAGE)
        s.add(plane(8, 2, false, 10, 250, 30, 40, 50, 60), 8, 2)
        s.add(plane(8, 2, false, 20, 250, 30, 40, 50, 60), 8, 2)
        val out = ByteArray(12)
        s.into(out, 1, 2)
        assertEquals(listOf(15, 250, 30, 40, 50, 60), (0 until 6).map { out[1 + it * 2].toInt() and 255 })
    }

    @Test fun `a light trail keeps its own colour`() {
        val s = Stack(2, 1, false, Blend.LIGHTEN)
        fun bytes(vararg v: Int) = ByteBuffer.allocateDirect(v.size).apply { v.forEachIndexed { i, b -> put(i, b.toByte()) } }
        s.add(bytes(128, 200), 2, 1, bytes(20, 20, 90, 90), 4)
        s.add(bytes(60, 128), 2, 1, bytes(250, 250, 10, 10), 4)
        val out = ByteArray(2)
        s.into(out, 0, 1)
        assertEquals("the red light, then the sky", listOf(60, 200), out.map { it.toInt() and 255 })
    }

    @Test fun `curves only rise and span what they should`() {
        for (c in Curve.entries) for (contrast in listOf(-1.0, 0.0, 1.0)) for (shadows in listOf(-1.0, 0.0, 1.0)) {
            val p = Curves.build(c, contrast, shadows, 64)
            assertEquals(128, p.size)
            assertEquals(0f, p[0], 0f)
            assertEquals(1f, p[126], 0f)
            for (i in 2 until 128) assertTrue("$c $contrast $shadows", p[i] >= p[i - 2] && p[i] in 0f..1f)
            if (c == Curve.STANDARD) assertEquals(1f, p[127], 0.01f)
        }
        fun mid(contrast: Double) = Curves.build(Curve.STANDARD, contrast, 0.0, 64).let { p -> p[2 * 50 + 1] - p[2 * 15 + 1] }
        assertTrue(mid(1.0) > mid(0.0) && mid(0.0) > mid(-1.0))
    }

    @Test fun `a pause leaves no hole and loses nothing`() {
        val c = FilmClock()
        assertNull(c.place(900))
        c.start(1000)
        c.pause(2000)
        c.pause(2100)
        assertTrue("taken before the pause, delivered after", c.wants(1990))
        assertFalse(c.wants(2050))
        c.resume(5000)
        c.resume(6000)
        assertFalse(c.wants(4999))
        assertTrue(c.wants(5001))
        assertEquals(990L, c.place(1990))
        assertEquals(1010L, c.place(5010))
        assertEquals(0 to 1, c.pausesBefore(1990) to c.pausesBefore(5010))
        c.stop(7000)
        assertFalse(c.wants(7001))
        // The next file begins at nothing again.
        c.startAgain()
        c.start(6000)
        assertEquals(500L, c.place(6500))
        assertNull(c.place(5500))
    }

    @Test fun `sound keeps time with a clock that drifts, lies or stops`() {
        val length = 1024 * 1_000_000_000L / 48_000
        fun last(chunks: Int, gap: Long = 0, measured: (Long) -> Long?): Pair<Long, Long> {
            val c = SoundClock(48_000)
            var before = -1L
            var at = 0L
            var now = 1_000_000_000L
            repeat(chunks) { i ->
                now += length * 1001 / 1000 + if (i == chunks / 2) gap else 0
                at = c.next(1024, now + i % 3 * 2_000_000L, measured(now - length))
                assertTrue("never backwards", at > before)
                before = at
            }
            return at to now - length
        }
        for ((name, m) in listOf<Pair<String, (Long) -> Long?>>("exact" to { it }, "silent" to { null }, "nonsense" to { it * 3 })) {
            val (at, truth) = last(5000, measured = m)
            assertEquals(name, truth.toDouble(), at.toDouble(), 20e6)
        }
        val (at, truth) = last(500, gap = 3_000_000_000L) { null }
        assertEquals("after a gap", truth.toDouble(), at.toDouble(), 20e6)
    }

    @Test fun names() {
        val at = LocalDateTime.of(2026, 12, 25, 9, 5, 7)
        assertEquals("AP_20261225_090507", Names.file("AP_", at))
        assertEquals("A20261225_090507_002", Names.file("A/../", at, 2))
        assertEquals("0:07", Durations.clock(7))
        assertEquals("1:02:05", Durations.clock(3725))
    }

    @Test fun `a grey card is measured back to the light it stood in`() {
        val sensor = SensorColour(
            2856.0, 6504.0,
            Mat3(doubleArrayOf(1.22, -0.52, -0.09, -0.42, 1.38, 0.03, -0.06, 0.21, 0.62)),
            Mat3(doubleArrayOf(0.98, -0.34, -0.13, -0.44, 1.31, 0.13, -0.09, 0.24, 0.56)),
            Mat3(doubleArrayOf(0.66, 0.20, 0.10, 0.26, 0.74, 0.00, 0.01, -0.15, 0.97)),
            Mat3(doubleArrayOf(0.64, 0.17, 0.15, 0.24, 0.72, 0.04, 0.00, -0.21, 1.03)),
        )
        val set = WhiteBalance.solve(5000, 0, sensor)!!
        for ((k, tint) in listOf(4000 to 10, 5000 to 0, 6500 to -14)) {
            val g = WhiteBalance.gains(k, tint, sensor)!!
            val card = DoubleArray(3) { 0.2 / g[it] }
            val seen = set.transform * DoubleArray(3) { card[it] * set.gains[it] }
            val (fk, ft) = GreyCard.solve(seen, set, sensor)!!
            assertEquals(k.toDouble(), fk.toDouble(), 100.0)
            assertEquals(tint.toDouble(), ft.toDouble(), 2.0)
        }
        assertNull("clipped", GreyCard.solve(doubleArrayOf(1.0, 1.0, 1.0), set, sensor))
    }

    @Test fun `saturation leaves grey alone`() {
        for (s in listOf(0.0, 0.5, 1.0, 1.6)) (saturation(s) * doubleArrayOf(0.4, 0.4, 0.4)).forEach { assertEquals(0.4, it, 1e-9) }
        val mono = saturation(0.0) * doubleArrayOf(0.9, 0.2, 0.1)
        assertEquals(mono[0], mono[2], 1e-9)
    }
}
