package com.carnationcrab.aperture.core

import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow

/** A 3×3 matrix by rows. */
class Mat3(val m: DoubleArray) {
    init { require(m.size == 9) }

    operator fun times(o: Mat3) = Mat3(DoubleArray(9) { i ->
        val r = i / 3
        val c = i % 3
        (0..2).sumOf { m[r * 3 + it] * o.m[it * 3 + c] }
    })

    operator fun times(v: DoubleArray) = DoubleArray(3) { r -> (0..2).sumOf { m[r * 3 + it] * v[it] } }

    fun mix(o: Mat3, t: Double) = Mat3(DoubleArray(9) { m[it] * (1 - t) + o.m[it] * t })

    fun inverse(): Mat3? {
        val (a, b, c) = m.slice(0..2)
        val (d, e, f) = m.slice(3..5)
        val (g, h, i) = m.slice(6..8)
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-9) return null
        return Mat3(
            doubleArrayOf(
                e * i - f * h, c * h - b * i, b * f - c * e,
                f * g - d * i, a * i - c * g, c * d - a * f,
                d * h - e * g, b * g - a * h, a * e - b * d,
            ).map { it / det }.toDoubleArray(),
        )
    }

    companion object {
        val IDENTITY = diagonal(1.0, 1.0, 1.0)
        fun diagonal(a: Double, b: Double, c: Double) = Mat3(doubleArrayOf(a, 0.0, 0.0, 0.0, b, 0.0, 0.0, 0.0, c))
    }
}

/** What the maker measured of the sensor's colour under two reference lights, as Android reports it. */
class SensorColour(
    val light1Kelvin: Double,
    val light2Kelvin: Double,
    /** XYZ to sensor. */
    val colour1: Mat3,
    val colour2: Mat3,
    /** White-balanced sensor to XYZ under D50. */
    val forward1: Mat3,
    val forward2: Mat3,
    /** This unit's difference from the reference sensor. */
    val calibration1: Mat3 = Mat3.IDENTITY,
    val calibration2: Mat3 = Mat3.IDENTITY,
) {
    /** How far from light 1 to light 2 a colour temperature lies; evenly spaced in 1/K, as the DNG format does it. */
    internal fun blend(kelvin: Double): Double {
        if (light1Kelvin == light2Kelvin) return 0.0
        return ((1 / kelvin - 1 / light1Kelvin) / (1 / light2Kelvin - 1 / light1Kelvin)).coerceIn(0.0, 1.0)
    }
}

/** White balance set by hand: a colour temperature and a tint to the sensor's gains and colour matrix. */
object WhiteBalance {
    const val MIN_KELVIN = 2000
    const val MAX_KELVIN = 10000
    const val KELVIN_STEP = 100
    const val MAX_TINT = 50

    class Setting(
        /** Red, green and blue gains, the smallest of them 1. */
        val gains: DoubleArray,
        /** White-balanced sensor colour to linear sRGB; neutral stays neutral. */
        val transform: Mat3,
    )

    private val XYZ_D50_TO_SRGB = Mat3(
        doubleArrayOf(3.1338561, -1.6168667, -0.4906146, -0.9787684, 1.9161415, 0.0334540, 0.0719453, -0.2289914, 1.4052427),
    )

    fun solve(kelvin: Int, tint: Int, sensor: SensorColour): Setting? {
        val t = sensor.blend(kelvin.toDouble())
        val calibration = sensor.calibration1.mix(sensor.calibration2, t)
        val neutral = calibration * sensor.colour1.mix(sensor.colour2, t) * white(kelvin.toDouble(), tint)
        if (neutral.any { it <= 1e-6 }) return null
        val inverseCalibration = calibration.inverse() ?: return null
        val reference = inverseCalibration * neutral
        if (reference.any { it <= 1e-6 }) return null

        val raw = neutral.map { neutral[1] / it }
        val least = raw.min()
        val gains = raw.map { it / least }.toDoubleArray()

        // The gains have already been applied when the matrix is, so they are taken out before the maker's chain.
        val scale = neutral[0] * gains[0]
        val ungain = Mat3.diagonal(scale / gains[0], scale / gains[1], scale / gains[2])
        val balance = Mat3.diagonal(1 / reference[0], 1 / reference[1], 1 / reference[2])
        val matrix = XYZ_D50_TO_SRGB * sensor.forward1.mix(sensor.forward2, t) * balance * inverseCalibration * ungain
        val rows = matrix * doubleArrayOf(1.0, 1.0, 1.0)
        if (rows.any { it <= 1e-6 }) return null
        return Setting(gains, Mat3.diagonal(1 / rows[0], 1 / rows[1], 1 / rows[2]) * matrix)
    }

    /** Only the gains of [solve]: cheap enough to try thousands. */
    internal fun gains(kelvin: Int, tint: Int, sensor: SensorColour): DoubleArray? {
        val t = sensor.blend(kelvin.toDouble())
        val neutral = sensor.calibration1.mix(sensor.calibration2, t) * (sensor.colour1.mix(sensor.colour2, t) * white(kelvin.toDouble(), tint))
        if (neutral.any { it <= 1e-6 }) return null
        return DoubleArray(3) { neutral[1] / neutral[it] }
    }

    /**
     * XYZ of a white at [kelvin]. The setting names what it does to the picture: a positive [tint] takes the light
     * to be greener than the curve, so the picture turns towards magenta.
     */
    internal fun white(kelvin: Double, tint: Int): DoubleArray {
        val (x, y) = chromaticity(kelvin)
        val (u, v) = uv(x, y)
        // Tint works at right angles to the curve in CIE 1960 (u, v), where green is up and to the left.
        val (x2, y2) = chromaticity(kelvin * 1.01)
        val (u2, v2) = uv(x2, y2)
        val length = hypot(u2 - u, v2 - v)
        val offset = tint / 3000.0
        // Hotter light runs down and to the left along the curve, so this normal points to green.
        val un = u + (v2 - v) / length * offset
        val vn = v - (u2 - u) / length * offset
        val d = 2 * un - 8 * vn + 4
        val xt = 3 * un / d
        val yt = 2 * vn / d
        return doubleArrayOf(xt / yt, 1.0, (1 - xt - yt) / yt)
    }

    private fun uv(x: Double, y: Double): Pair<Double, Double> {
        val d = -2 * x + 12 * y + 3
        return 4 * x / d to 6 * y / d
    }

    /** Incandescent light below 4000 K, daylight above 5000 K, and a blend between. */
    private fun chromaticity(k: Double): Pair<Double, Double> = when {
        k <= 4000 -> planck(k)
        k >= 5000 -> daylight(k)
        else -> {
            val t = (k - 4000) / 1000
            val a = planck(k)
            val b = daylight(k)
            a.first * (1 - t) + b.first * t to a.second * (1 - t) + b.second * t
        }
    }

    private fun planck(k: Double): Pair<Double, Double> {
        val x = if (k <= 4000) {
            -0.2661239e9 / k.pow(3) - 0.2343589e6 / k.pow(2) + 0.8776956e3 / k + 0.179910
        } else {
            -3.0258469e9 / k.pow(3) + 2.1070379e6 / k.pow(2) + 0.2226347e3 / k + 0.240390
        }
        val y = when {
            k <= 2222 -> -1.1063814 * x.pow(3) - 1.34811020 * x.pow(2) + 2.18555832 * x - 0.20219683
            k <= 4000 -> -0.9549476 * x.pow(3) - 1.37418593 * x.pow(2) + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x.pow(3) - 5.87338670 * x.pow(2) + 3.75112997 * x - 0.37001483
        }
        return x to y
    }

    private fun daylight(k: Double): Pair<Double, Double> {
        val x = if (k <= 7000) {
            -4.6070e9 / k.pow(3) + 2.9678e6 / k.pow(2) + 0.09911e3 / k + 0.244063
        } else {
            -2.0064e9 / k.pow(3) + 1.9018e6 / k.pow(2) + 0.24748e3 / k + 0.237040
        }
        return x to -3.000 * x * x + 2.870 * x - 0.275
    }
}

/** Light a photographer knows by name. */
enum class Light(val label: String, val kelvin: Int, val tint: Int = 0) {
    CANDLE("Candle", 2000), TUNGSTEN("Tungsten", 2900), WARM_LED("Warm LED", 3500), FLUORESCENT("Fluorescent", 4200, 12), DAYLIGHT("Daylight", 5500),
    FLASH("Flash", 6000), CLOUD("Cloud", 6500), SHADE("Shade", 7500), BLUE_HOUR("Blue hour", 9500)
}

/** White balance measured from something grey. */
object GreyCard {
    /**
     * Temperature and tint that make [seen] neutral. [seen] is linear sRGB as displayed, photographed with
     * [current]. Null when what was seen is too dark, too bright or nowhere near grey.
     */
    fun solve(seen: DoubleArray, current: WhiteBalance.Setting, sensor: SensorColour): Pair<Int, Int>? {
        if (seen.any { it < 0.01 || it > 0.95 }) return null
        val balanced = (current.transform.inverse() ?: return null) * seen
        val raw = DoubleArray(3) { balanced[it] / current.gains[it] }
        if (raw.any { it <= 1e-6 }) return null
        val red = ln(raw[1] / raw[0])
        val blue = ln(raw[1] / raw[2])
        var best: Pair<Int, Int>? = null
        var least = Double.MAX_VALUE
        for (k in WhiteBalance.MIN_KELVIN..WhiteBalance.MAX_KELVIN step WhiteBalance.KELVIN_STEP) {
            for (t in -WhiteBalance.MAX_TINT..WhiteBalance.MAX_TINT step 2) {
                val g = WhiteBalance.gains(k, t, sensor) ?: continue
                val off = hypot(ln(g[0] / g[1]) - red, ln(g[2] / g[1]) - blue)
                if (off < least) {
                    least = off
                    best = k to t
                }
            }
        }
        return best.takeIf { least < 0.12 }
    }
}

/** More or less colour, or none, in linear sRGB. Greys stay as they are. */
fun saturation(amount: Double): Mat3 {
    val l = doubleArrayOf(0.2126, 0.7152, 0.0722)
    return Mat3(DoubleArray(9) { i -> (1 - amount) * l[i % 3] + if (i / 3 == i % 3) amount else 0.0 })
}

/**
 * Reads the phone's automatic balance back as a colour temperature, from the gains it chose. Every temperature is
 * solved once, here, so that asking is cheap enough to do while the camera runs.
 */
class KelvinScale(sensor: SensorColour) {
    private val marks: List<Pair<Int, Double>> = (WhiteBalance.MIN_KELVIN..WhiteBalance.MAX_KELVIN step WhiteBalance.KELVIN_STEP).mapNotNull { k ->
        WhiteBalance.solve(k, 0, sensor)?.let { k to ln(it.gains[0] / it.gains[2]) }
    }

    fun read(red: Double, blue: Double): Int? {
        if (red <= 0 || blue <= 0) return null
        val wanted = ln(red / blue)
        return marks.minByOrNull { kotlin.math.abs(it.second - wanted) }?.first
    }
}
