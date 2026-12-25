package com.carnationcrab.aperture.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/** The size of a negative. The square needs a mask in the camera and gives more frames to a roll. */
enum class Negative(val label: String, val longMm: Double, val shortMm: Double, val frames: Int) {
    SIX_NINE("6\u00D79", 84.0, 56.0, 8), SIX_SIX("6\u00D76", 56.0, 56.0, 12);

    val halfDiagonalMm get() = hypot(longMm, shortMm) / 2
    val aspect get() = if (this == SIX_NINE) Aspect.THREE_TWO else Aspect.SQUARE
}

/**
 * The Moskva-5 (KMZ, Krasnogorsk, 1956 to 1960): a folding rangefinder camera for 120 film with the Industar-24
 * 105 mm f/3.5, four lenses in three groups, and the Moment-24S leaf shutter. docs/MOSKVA-5.md says where each
 * figure comes from and which are estimates.
 */
object Moskva {
    const val FOCAL_MM = 105.0

    /** Engraved on the lens. The iris has no clicks, so it can also stand between two of them. */
    val apertures = listOf(3.5, 4.0, 5.6, 8.0, 11.0, 16.0, 22.0, 32.0)
    val stops: List<Double> = apertures.zipWithNext { a, b -> listOf(a, sqrt(a * b)) }.flatten() + apertures.last()

    /** Seconds as fractions; null is B, open for as long as the button is held. */
    val speeds: List<Int?> = listOf(null, 1, 2, 5, 10, 25, 50, 100, 250)

    /** Engraved on the distance ring, in metres. */
    val distances = listOf(Double.POSITIVE_INFINITY, 15.0, 8.0, 5.0, 4.0, 3.0, 2.5, 2.0, 1.7, 1.5)
    const val DISTANCE_STEPS = 73

    /** The ring turns the front lens, so equal turns are equal steps in dioptres. */
    fun dioptres(step: Int): Double = step / (DISTANCE_STEPS - 1.0) / distances.last()
    fun metres(step: Int): Double = if (step <= 0) Double.POSITIVE_INFINITY else 1 / dioptres(step)
    fun step(metres: Double): Int = (distances.last() / metres * (DISTANCE_STEPS - 1)).let { Math.round(it).toInt() }.coerceIn(0, DISTANCE_STEPS - 1)

    /** Two red dots for a quick picture: set to both, everything from 4.5 m is sharp. */
    val DOT_DISTANCE = step(11.0)
    val DOT_STOP = stops.indexOfFirst { it > 11.5 }

    /** The camera's own depth scale allows this much blur on the negative. */
    const val CONFUSION_MM = 0.1

    fun glass(stop: Double, negative: Negative) = Glass(FOCAL_MM, stop, negative.halfDiagonalMm * 2, CONFUSION_MM)

    /**
     * The rangefinder's windows are 65 mm apart. Out by one dioptre its images part by 0.065 radians, given here as a
     * share of a finder that sees 0.8 radians along the frame.
     */
    const val RANGEFINDER = 0.065f / 0.8f

    /** How much light four uncemented surfaces and one coat let through, against what light meters take for granted. */
    private const val TRANSMISSION = 0.80
    private const val METER_ASSUMES = 0.90

    /**
     * Stops the negative is over (+) or under (−) exposed in light of [lightValue] (as at ISO 100), with the shutter
     * open for [seconds] at [stop] on film of [iso].
     */
    fun error(lightValue: Double, stop: Double, seconds: Double, iso: Int): Double =
        lightValue - (log2(stop * stop / seconds) - log2(iso / 100.0)) + log2(TRANSMISSION / METER_ASSUMES)

    /** The engraved speed that comes nearest to a right exposure, or null if it takes longer than the shutter runs by itself. */
    fun advise(lightValue: Double, stop: Double, iso: Int): Int? =
        speeds.filterNotNull().minBy { abs(error(lightValue, stop, 1.0 / it, iso)) }.takeIf { error(lightValue, stop, 1.0 / it, iso) > -0.75 }

    /** Diameter of the blur of something [z] dioptres away on the negative, in millimetres. */
    fun blurMm(stop: Double, z: Double, focus: Double): Double = FOCAL_MM / stop / 1000 * abs(z - focus) * FOCAL_MM

    /**
     * How far to zoom a camera so that it sees what this one does. [equivalentMm] is its focal length on full frame
     * across the diagonal, and its picture is 4:3.
     */
    fun zoom(equivalentMm: Int, negative: Negative): Double {
        val across = 43.267 / 2 / equivalentMm
        return if (negative == Negative.SIX_NINE) across * 0.8 / (negative.longMm / 2 / FOCAL_MM) else across * 0.6 / (negative.shortMm / 2 / FOCAL_MM)
    }

    /** What the lens does to light away from the middle; [r] is the distance on the negative in millimetres. */
    class Lens(val stop: Double) {
        /** 1 wide open, 0 from f/8 on: how much the faults of a wide aperture show. */
        val open: Double = (log2(8.0 / stop) / log2(8.0 / 3.5)).coerceIn(0.0, 1.0)

        /** Share of the light that arrives: the cosine law, and the barrel in the way when wide open. */
        fun light(r: Double): Double {
            val natural = cos(atan(r / FOCAL_MM)).pow(4)
            val edge = (r / Negative.SIX_NINE.halfDiagonalMm).coerceIn(0.0, 1.2)
            return natural * (1 - 0.5 * open * edge * edge * edge)
        }

        /** Lines to the millimetre. The factory asked for 23 in the middle and 13 at the edge; stopping down helps the edge most. */
        fun lines(r: Double): Double {
            val edge = (r / Negative.SIX_NINE.halfDiagonalMm).coerceIn(0.0, 1.0)
            val middle = 23 + 17 * (1 - open)
            val rim = 13 + 17 * (1 - open)
            val lens = middle + (rim - middle) * edge * edge
            // Past f/16 the small opening itself blurs: about 1400 / N lines.
            val opening = 1400 / stop
            return 1 / sqrt(1 / (lens * lens) + 1 / (opening * opening))
        }

        /** The same as a blur, one standard deviation in millimetres: that at which so many lines keep a seventh of their contrast. */
        fun softnessMm(r: Double): Double = sqrt(-ln(0.15) / (2 * Math.PI * Math.PI)) / lines(r)
    }
}

/** One frame's way from the phone's picture to a Moskva's print, in the figures the darkroom works with. */
class Development(
    longPixels: Int,
    val negative: Negative,
    val stop: Double,
    /** Where the distance ring stood, in dioptres. */
    val focus: Double,
    /** Over- or underexposure, from [Moskva.error]. */
    val stops: Double,
    val film: Emulsion,
    /** Width of the phone lens's own opening, in millimetres. */
    pupilMm: Double,
) {
    val lens = Moskva.Lens(stop)
    val pixelMm = negative.longMm / longPixels

    /** Blur in pixels of diameter for every dioptre out of focus: this camera's, and what the phone gave already. */
    val blur = Moskva.blurMm(stop, 1.0, 0.0) / pixelMm
    val own = pupilMm / 1000 * Moskva.FOCAL_MM / pixelMm
    val middleLines = 23 + 17 * (1 - lens.open)
    val rimLines = 13 + 17 * (1 - lens.open)
    val openingLines = 1400 / stop
    val grain = Emulsion.noise(film.granularity, pixelMm)

    /** Greatest radius of blur for things between [least] and [most] dioptres away. More than [MOST] is not worth the wait. */
    fun widest(least: Double, most: Double): Double = (maxOf(abs(least - focus), abs(most - focus)) * sqrt(maxOf(0.0, blur * blur - own * own)) / 2).coerceAtMost(MOST) + 3

    /** Whether distance matters to this frame at all. Stopped far down, a Moskva blurs no more than the phone did. */
    val needsDistance get() = blur > own * 1.25

    companion object {
        const val MOST = 90.0
    }
}
