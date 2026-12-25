package com.carnationcrab.aperture.core

import kotlin.math.hypot
import kotlin.math.roundToInt

object Focus {
    const val INFINITY = "\u221E"

    /** A focus distance in dioptres as a lens barrel marks it. */
    fun format(dioptres: Float): String = if (dioptres <= 0.02f) INFINITY else metres(1.0 / dioptres)

    fun metres(m: Double): String = when {
        m.isInfinite() || m > 1000 -> INFINITY
        m >= 10 -> "${m.roundToInt()} m"
        m >= 1 -> "${Stops.plain(m, 1)} m"
        m >= 0.1 -> "${(m * 100).roundToInt()} cm"
        else -> "${Stops.plain(m * 100, 1)} cm"
    }

    /** Dioptres for [frames] pictures from [near] to [far], evenly spaced as the lens moves. */
    fun steps(near: Float, far: Float, frames: Int): List<Float> =
        if (frames < 2) listOf(near) else List(frames) { near + (far - near) * it / (frames - 1) }
}

/** What a lens is, in millimetres. */
class Glass(
    val focalMm: Double,
    val aperture: Double,
    val sensorDiagonalMm: Double,
    /** The blur a print hides, in millimetres: a fifteen-hundredth of the diagonal, 0.029 mm on full frame. */
    private val confusion: Double = sensorDiagonalMm / 1500,
) {

    val hyperfocalM: Double = (focalMm * focalMm / (aperture * confusion) + focalMm) / 1000

    /** Nearest and farthest that look sharp with the lens set to [dioptres], in metres. */
    fun depth(dioptres: Float): Pair<Double, Double> {
        if (dioptres <= 0f) return hyperfocalM to Double.POSITIVE_INFINITY
        val s = 1.0 / dioptres
        val f = focalMm / 1000
        val h = hyperfocalM
        val near = s * (h - f) / (h + s - 2 * f)
        val far = if (s >= h) Double.POSITIVE_INFINITY else s * (h - f) / (h - s)
        return near to far
    }
}

object Optics {
    private const val FULL_FRAME_DIAGONAL_MM = 43.267

    /** Focal length on full frame with the same view across the diagonal. */
    fun equivalentMm(focalMm: Float, sensorWidthMm: Float, sensorHeightMm: Float): Int {
        val diagonal = hypot(sensorWidthMm.toDouble(), sensorHeightMm.toDouble())
        return if (diagonal <= 0) focalMm.roundToInt() else (focalMm * FULL_FRAME_DIAGONAL_MM / diagonal).roundToInt()
    }
}

/** The shape of the finished picture, long side to short. Null keeps the whole sensor. */
enum class Aspect(val label: String, val ratio: Double?) {
    FULL("4:3", null), THREE_TWO("3:2", 3 / 2.0), WIDE("16:9", 16 / 9.0), PANORAMA("65:24", 65 / 24.0), FIVE_FOUR("5:4", 5 / 4.0), SQUARE("1:1", 1.0);

    /** The largest centred part of a [width] by [height] picture with this shape: left, top, width, height. */
    fun crop(width: Int, height: Int): IntArray {
        val r = ratio ?: return intArrayOf(0, 0, width, height)
        val long = maxOf(width, height)
        val short = minOf(width, height)
        var l = long
        var s = short
        if (long.toDouble() / short > r) l = (short * r).roundToInt() else s = (long / r).roundToInt()
        // JPEG stores colour for pairs of pixels.
        l = l / 2 * 2
        s = s / 2 * 2
        val w = if (width >= height) l else s
        val h = if (width >= height) s else l
        return intArrayOf((width - w) / 4 * 2, (height - h) / 4 * 2, w, h)
    }
}
