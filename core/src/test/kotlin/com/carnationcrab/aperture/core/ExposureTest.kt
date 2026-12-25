package com.carnationcrab.aperture.core

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Test

class ExposureTest {
    private val limits = Metering.Limits(50_000, 16 * Stops.SECOND, 20, 3200)

    @Test fun `shutter marks`() {
        val s = Stops.shutters(limits.minTimeNs, limits.maxTimeNs)
        assertEquals("1/20000", Stops.formatShutter(s.first()))
        assertEquals("the sensor's own longest", "16 s", Stops.formatShutter(s.last()))
        assertEquals(s, s.sorted())
        assertEquals("1/250", Stops.formatShutter(4_000_000))
        assertEquals("1/60", Stops.formatShutter(16_666_667))
        assertEquals("0.3 s", Stops.formatShutter(300_000_000))
        assertEquals("1/110", Stops.formatShutter(Stops.SECOND / 110))
    }

    @Test fun `every mark reads as itself`() {
        for (marks in listOf(Stops.shutters(1, 60 * Stops.SECOND), Stops.filmShutters(1, 24), Stops.filmShutters(1, 60))) {
            val shown = marks.map(Stops::formatShutter)
            assertEquals(shown.size, shown.toSet().size)
        }
    }

    @Test fun `filming never asks for longer than a frame`() {
        for (fps in listOf(24, 30, 60, 240)) {
            assertEquals(Stops.SECOND / fps, Stops.filmShutters(1000, fps).last())
            assertEquals("360°", Stops.formatAngle(Stops.angles(1000, fps).last(), fps))
        }
        assertEquals("180°", Stops.formatAngle(Stops.SECOND / 48, 24))
        assertEquals("172.8°", Stops.formatAngle(Stops.angleToNs(172.8, 24), 24))
        assertEquals("1/48", Stops.formatShutter(Stops.angleToNs(180.0, 24)))
        assertEquals("1/50", Stops.formatShutter(Stops.angleToNs(172.8, 24)))
    }

    @Test fun `iso marks include the sensor's own ends`() {
        val i = Stops.sensitivities(21, 10733)
        assertEquals(21, i.first())
        assertEquals(10733, i.last())
        assertEquals(i.indexOf(400), Stops.nearest(i, 410))
    }

    @Test fun ev() {
        assertEquals("+0.7", Stops.formatEv(2 / 3.0))
        assertEquals("\u22121", Stops.formatEv(-1.0))
        assertEquals("0", Stops.formatEv(-0.01))
    }

    /** A flat scene the meter can look at: brightness follows exposure, and the picture clips. */
    private fun meter(e: Metering.Exposure, brightness: Double) =
        log2((e.product * brightness).coerceIn(1e-4, 1.0) / Meter.MID_GREY)

    @Test fun `every automatic mode settles on a correct exposure`() {
        for ((time, iso) in listOf(true to false, false to true, false to false)) for (start in listOf(0.02, 1.0, 40.0)) {
            var e = Metering.Exposure(Stops.SECOND / 250, 200)
            val brightness = Meter.MID_GREY / e.product / start
            repeat(60) { e = Metering.step(e, meter(e, brightness), time, iso, limits) }
            val left = meter(e, brightness)
            val atEnd = if (time) e.iso == limits.minIso || e.iso == limits.maxIso else e.timeNs == Metering.HAND_HELD_NS
            assertTrue("time=$time iso=$iso start=$start off by $left at $e", abs(left) < 0.15 || atEnd)
            if (time) assertEquals(Stops.SECOND / 250, e.timeNs)
            if (iso) assertEquals(200, e.iso)
        }
    }

    @Test fun `caps are kept, even when they arrive after the exposure`() {
        val caps = Metering.Caps(Stops.SECOND / 500, 800)
        for (scene in listOf(1e-12, 1e-10, 1e-8)) {
            var e = Metering.Exposure(Stops.SECOND / 8, 3200)
            repeat(60) { e = Metering.step(e, meter(e, scene), false, false, limits, caps) }
            assertTrue("$e", e.timeNs <= Stops.SECOND / 500 && e.iso <= 800)
        }
    }

    @Test fun `program keeps the lowest iso while the shutter is fast`() {
        val bright = Metering.program(20.0 * Stops.SECOND / 1000, limits, Metering.HAND_HELD_NS, 3200)
        assertEquals(20, bright.iso)
        val dim = Metering.program(400.0 * Stops.SECOND / 60, limits, Metering.HAND_HELD_NS, 3200)
        assertEquals(400.0 * Stops.SECOND / 60, dim.product, dim.product * 0.02)
        assertTrue(dim.iso > 20 && dim.timeNs < Metering.HAND_HELD_NS)
    }

    @Test fun `brackets change time first and iso only at the end`() {
        val base = Metering.Exposure(Stops.SECOND / 100, 100)
        assertEquals(Metering.Exposure(Stops.SECOND / 25, 100), Metering.brighter(base, 2.0, limits))
        assertEquals(Metering.Exposure(Stops.SECOND / 400, 100), Metering.brighter(base, -2.0, limits))
        assertEquals(Metering.Exposure(Stops.SECOND / 50, 200), Metering.brighter(base, 2.0, limits, Stops.SECOND / 50))
        assertEquals(listOf(0.0, -1.0, 1.0, -2.0, 2.0), Bracket.offsets(5, 1.0))
        assertEquals(listOf(0.0), Bracket.offsets(1, 1.0))
    }

    @Test fun `a long exposure previews short and as bright`() {
        val p = Metering.preview(Metering.Exposure(Stops.SECOND, 100), limits)
        assertTrue(p.exposure.timeNs <= Metering.PREVIEW_MAX_NS)
        assertEquals(1200.0, p.exposure.iso.toDouble(), 2.0)
        assertEquals(0.0, p.shortfallStops, 0.01)
        val long = Metering.preview(Metering.Exposure(16 * Stops.SECOND, 100), limits)
        assertEquals(3200, long.exposure.iso)
        assertEquals(6.0, 2.0.pow(long.shortfallStops), 0.1)
    }

    @Test fun `patterns look where they say`() {
        val w = 24
        val luma = FloatArray(w * 32) { i -> if (i % w < w / 2) 0.72f else 0.045f }
        assertEquals(2.0, Meter.deviation(luma, w, Pattern.SPOT, 0.2f, 0.5f), 0.05)
        assertEquals(-2.0, Meter.deviation(luma, w, Pattern.SPOT, 0.8f, 0.5f), 0.05)
        val all = Meter.deviation(luma, w, Pattern.EVALUATIVE)
        assertTrue("$all", all > 0.5 && all < 1.5)
        // One small lamp in a dark room: the rest may go dark, the lamp may not clip.
        val lamp = FloatArray(w * 32) { if (it < 20) 1f else 0.02f }
        assertTrue(Meter.deviation(lamp, w, Pattern.HIGHLIGHT) > 0.3)
        assertTrue(Meter.deviation(lamp, w, Pattern.EVALUATIVE) < -2)
    }

    @Test fun `light value`() = assertEquals(15.0, Metering.lightValue(Metering.Exposure(Stops.SECOND / 125, 100), 16.0), 0.1)

    @Test fun focus() {
        assertEquals("\u221E", Focus.format(0f))
        assertEquals("2 m", Focus.format(0.5f))
        assertEquals("20 cm", Focus.format(5f))
        assertEquals("8.5 cm", Focus.metres(0.085))
        assertEquals(listOf(10f, 5f, 0f), Focus.steps(10f, 0f, 3))
    }

    @Test fun `depth of field`() {
        // A 50 mm lens at f/8 on full frame: hyperfocal near 10.9 m.
        val g = Glass(50.0, 8.0, 43.267)
        assertEquals(10.9, g.hyperfocalM, 0.1)
        val (near, far) = g.depth((1 / g.hyperfocalM).toFloat())
        assertEquals(g.hyperfocalM / 2, near, 0.05)
        assertTrue(far > 1000)
        val (n, f) = g.depth(1 / 3f)
        assertTrue(n < 3 && f > 3 && f < 5)
    }

    @Test fun `equivalent focal length`() = assertEquals(24, Optics.equivalentMm(6.9f, 9.79f, 7.37f))
}
