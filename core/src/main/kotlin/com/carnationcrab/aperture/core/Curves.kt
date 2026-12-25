package com.carnationcrab.aperture.core

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tanh

/** How light becomes tone. [PHONE] leaves it to the phone, which also lifts shadows and holds highlights by area. */
enum class Curve { PHONE, STANDARD, FLAT, LOG }

object Curves {
    /**
     * The curve as pairs of input and output, both 0–1, with [points] pairs. [contrast] runs from −1 to 1 and
     * [shadows] from −1 (deeper) to 1 (lifted).
     */
    fun build(curve: Curve, contrast: Double, shadows: Double, points: Int): FloatArray {
        val n = points.coerceIn(2, 64)
        val out = FloatArray(n * 2)
        var last = 0.0
        for (i in 0 until n) {
            // Closer together in the dark, where the curve bends most.
            val x = (i.toDouble() / (n - 1)).pow(2.0)
            var y = when (curve) {
                Curve.LOG -> log(x)
                Curve.FLAT -> 0.04 + 0.90 * srgb(x).pow(0.85)
                else -> srgb(x)
            }
            y = shaped(y, contrast)
            y += shadows * 0.35 * y * (1 - y).pow(3)
            y = y.coerceIn(last, 1.0)
            last = y
            out[i * 2] = x.toFloat()
            out[i * 2 + 1] = y.toFloat()
        }
        return out
    }

    private fun srgb(x: Double) = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055

    /** Six stops above middle grey are not there to be had; this spreads what the sensor gives evenly by stop. */
    private fun log(x: Double) = 0.09 + 0.86 * ln(1 + 200 * x) / ln(201.0)

    /** An S through middle grey for more contrast, its opposite for less. */
    private fun shaped(y: Double, contrast: Double): Double {
        if (contrast == 0.0) return y
        val k = 2.6
        val pivot = 0.46
        val s = { v: Double -> tanh(k * (v - pivot)) }
        val curved = (s(y) - s(0.0)) / (s(1.0) - s(0.0))
        return if (contrast > 0) y + (curved - y) * contrast else y + (y - curved) * -contrast * 0.8
    }
}
