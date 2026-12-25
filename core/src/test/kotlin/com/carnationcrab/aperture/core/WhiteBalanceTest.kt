package com.carnationcrab.aperture.core

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class WhiteBalanceTest {
    // A typical phone sensor: reference lights A and D65.
    private val sensor = SensorColour(
        2856.0, 6504.0,
        Mat3(doubleArrayOf(1.22, -0.52, -0.09, -0.42, 1.38, 0.03, -0.06, 0.21, 0.62)),
        Mat3(doubleArrayOf(0.98, -0.34, -0.13, -0.44, 1.31, 0.13, -0.09, 0.24, 0.56)),
        Mat3(doubleArrayOf(0.66, 0.20, 0.10, 0.26, 0.74, 0.00, 0.01, -0.15, 0.97)),
        Mat3(doubleArrayOf(0.64, 0.17, 0.15, 0.24, 0.72, 0.04, 0.00, -0.21, 1.03)),
    )

    @Test fun `daylight has the right chromaticity`() {
        val w = WhiteBalance.white(6504.0, 0)
        assertEquals(0.9504, w[0], 0.004)
        assertEquals(1.0888, w[2], 0.006)
        val a = WhiteBalance.white(2856.0, 0)
        assertEquals(1.0985, a[0], 0.01)
        assertEquals(0.3558, a[2], 0.01)
    }

    @Test fun `a white lit by the light it is set to comes out neutral`() {
        for (k in listOf(2000, 3200, 4500, 5600, 6500, 10000)) for (tint in listOf(-50, 0, 50)) {
            val s = WhiteBalance.solve(k, tint, sensor)!!
            assertEquals(1.0, s.gains.min(), 1e-9)
            val t = sensor.blend(k.toDouble())
            val seen = sensor.colour1.mix(sensor.colour2, t) * WhiteBalance.white(k.toDouble(), tint)
            val out = s.transform * DoubleArray(3) { seen[it] * s.gains[it] }
            assertTrue("$k/$tint ${out.toList()}", abs(out[0] / out[1] - 1) < 1e-6 && abs(out[2] / out[1] - 1) < 1e-6)
        }
    }

    @Test fun `higher numbers are warmer, plus tint is magenta`() {
        val cool = WhiteBalance.solve(3200, 0, sensor)!!.gains
        val warm = WhiteBalance.solve(7500, 0, sensor)!!.gains
        assertTrue(warm[0] / warm[2] > cool[0] / cool[2])
        val green = WhiteBalance.solve(5600, -40, sensor)!!.gains
        val magenta = WhiteBalance.solve(5600, 40, sensor)!!.gains
        assertTrue(magenta[1] / magenta[0] < green[1] / green[0])
    }

    @Test fun `the automatic balance can be read back`() {
        val scale = KelvinScale(sensor)
        assertNull(scale.read(0.0, 1.0))
        for (k in listOf(2800, 4300, 5600, 8000)) {
            val g = WhiteBalance.solve(k, 0, sensor)!!.gains
            assertEquals(k.toDouble(), scale.read(g[0], g[2])!!.toDouble(), 100.0)
        }
    }

    @Test fun `a sensor that says nothing useful gives no setting`() {
        val zero = Mat3(DoubleArray(9))
        assertNull(WhiteBalance.solve(5600, 0, SensorColour(2856.0, 6504.0, zero, zero, zero, zero)))
    }

    @Test fun inverse() {
        val m = sensor.colour1
        val i = (m * m.inverse()!!).m
        Mat3.IDENTITY.m.forEachIndexed { n, v -> assertEquals(v, i[n], 1e-9) }
        assertNull(Mat3(DoubleArray(9)).inverse())
    }
}
