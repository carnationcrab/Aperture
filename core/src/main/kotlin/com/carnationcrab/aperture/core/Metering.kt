package com.carnationcrab.aperture.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** What part of the picture sets the exposure. */
enum class Pattern { EVALUATIVE, CENTRE, SPOT, HIGHLIGHT }

/** Brightness of a small copy of the preview, in linear light. */
object Meter {
    /** Mid grey, in linear light. */
    const val MID_GREY = 0.18

    /** Where the brightest hundredth of the picture is put when metering for highlights. */
    private const val BRIGHT = 0.80

    /**
     * Stops the picture stands above (+) or below (−) a middle exposure. [luma] is linear, 0–1, by rows from
     * the top, [width] across. The point is 0–1 from the top left.
     */
    fun deviation(luma: FloatArray, width: Int, pattern: Pattern, x: Float = 0.5f, y: Float = 0.5f): Double {
        if (luma.isEmpty()) return 0.0
        if (pattern == Pattern.HIGHLIGHT) return highlights(luma)
        val height = luma.size / width
        val spread = when (pattern) {
            Pattern.SPOT -> 0.05
            Pattern.CENTRE -> 0.18
            else -> 0.45
        }
        var sum = 0.0
        var weights = 0.0
        for (row in 0 until height) for (col in 0 until width) {
            val dx = ((col + 0.5) / width - x) * width / height
            val dy = (row + 0.5) / height - y
            val w = exp(-(dx * dx + dy * dy) / (2 * spread * spread))
            sum += w * luma[row * width + col]
            weights += w
        }
        return log2((sum / weights).coerceIn(1e-4, 1.0) / MID_GREY)
    }

    private fun highlights(luma: FloatArray): Double {
        val sorted = luma.copyOf().also { it.sort() }
        val brightest = sorted[((sorted.size - 1) * 0.99).toInt()].toDouble()
        val clipped = luma.count { it > 0.97f }.toDouble() / luma.size
        // Clipped light cannot say how far over it is, so the more of it there is, the bigger the step down.
        return log2(brightest.coerceIn(1e-4, 1.0) / BRIGHT) + if (clipped > 0.01) 0.5 + clipped * 2 else 0.0
    }
}

/**
 * Exposure whenever this app sets it. The phone's own metering stops the moment shutter or ISO is set by an
 * app, so the brightness of the preview is read instead.
 */
object Metering {
    data class Exposure(val timeNs: Long, val iso: Int) {
        val product: Double get() = timeNs.toDouble() * iso
    }

    data class Limits(val minTimeNs: Long, val maxTimeNs: Long, val minIso: Int, val maxIso: Int)

    /** How far an automatic exposure may go. Null leaves it to the sensor's limits, or to what a hand can hold. */
    data class Caps(val slowestNs: Long? = null, val highestIso: Int? = null) {
        val none get() = slowestNs == null && highestIso == null
    }

    /** What the preview runs at: long exposures are shortened and lifted in ISO, so framing stays live. */
    data class Preview(val exposure: Exposure, val shortfallStops: Double)

    const val PREVIEW_MAX_NS = Stops.SECOND / 12

    /** Longer than this cannot be held by hand, and nobody asked for it. */
    const val HAND_HELD_NS = Stops.SECOND / 8

    fun preview(shot: Exposure, limits: Limits): Preview {
        val time = shot.timeNs.coerceAtMost(PREVIEW_MAX_NS)
        val iso = (shot.product / time).coerceIn(limits.minIso.toDouble(), limits.maxIso.toDouble()).roundToInt()
        val e = Exposure(time, iso)
        return Preview(e, log2(shot.product / e.product).coerceAtLeast(0.0))
    }

    /**
     * One step towards a correct exposure, moving whichever of time and ISO is not held. Small errors are left
     * alone so the picture does not breathe.
     */
    fun step(current: Exposure, deviation: Double, holdTime: Boolean, holdIso: Boolean, limits: Limits, caps: Caps = Caps()): Exposure {
        if (holdTime && holdIso) return current
        val still = abs(deviation) < 0.1
        val change = if (still) 1.0 else 2.0.pow((-deviation * 0.4).coerceIn(-1.5, 1.5))
        val longest = minOf(limits.maxTimeNs, caps.slowestNs ?: HAND_HELD_NS).coerceAtLeast(limits.minTimeNs)
        val highest = minOf(limits.maxIso, caps.highestIso ?: limits.maxIso).coerceAtLeast(limits.minIso)
        return when {
            holdTime -> if (still && current.iso <= highest) current else current.copy(iso = (current.iso * change).coerceIn(limits.minIso.toDouble(), highest.toDouble()).roundToInt())
            holdIso -> if (still && current.timeNs <= longest) current else current.copy(timeNs = (current.timeNs * change).toLong().coerceIn(limits.minTimeNs, longest))
            else -> {
                val next = program(current.product * change, limits, longest, highest)
                if (still && abs(log2(next.product / current.product)) < 0.05 && current.timeNs <= longest && current.iso <= highest) current else next
            }
        }
    }

    /**
     * Program exposure: ISO stays at its lowest while the shutter can still be held, then both rise together to
     * the caps.
     */
    fun program(product: Double, limits: Limits, longestNs: Long, highestIso: Int): Exposure {
        // Down to here the lowest ISO is kept.
        val easy = minOf(longestNs, Stops.SECOND / 125).coerceAtLeast(limits.minTimeNs)
        val atBase = product / limits.minIso
        if (atBase <= easy) return Exposure(atBase.toLong().coerceAtLeast(limits.minTimeNs), limits.minIso)
        val over = product / (easy.toDouble() * limits.minIso)
        // Two thirds of what is missing comes from ISO, a third from time, until either runs out.
        var time = (easy * over.pow(1 / 3.0)).coerceAtMost(longestNs.toDouble())
        val iso = (product / time).coerceIn(limits.minIso.toDouble(), highestIso.toDouble())
        time = (product / iso).coerceIn(limits.minTimeNs.toDouble(), longestNs.toDouble())
        return Exposure(time.toLong(), iso.roundToInt())
    }

    /** [from] made [stops] brighter, by time as far as it goes ([longestNs]) and by ISO for the rest. */
    fun brighter(from: Exposure, stops: Double, limits: Limits, longestNs: Long = limits.maxTimeNs): Exposure {
        val wanted = from.product * 2.0.pow(stops)
        val time = (wanted / from.iso).coerceIn(limits.minTimeNs.toDouble(), minOf(longestNs, limits.maxTimeNs).toDouble())
        val iso = (wanted / time).coerceIn(limits.minIso.toDouble(), limits.maxIso.toDouble())
        return Exposure(time.toLong(), iso.roundToInt())
    }

    /** Exposure value at ISO 100, as a hand-held meter gives it. */
    fun lightValue(e: Exposure, aperture: Double): Double =
        log2(aperture * aperture / (e.timeNs.toDouble() / Stops.SECOND) * 100 / e.iso)
}
