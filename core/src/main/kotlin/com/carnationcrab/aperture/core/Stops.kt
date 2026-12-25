package com.carnationcrab.aperture.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Shutter speeds and sensitivities in the third stops a camera's dials are marked in. */
object Stops {
    const val SECOND = 1_000_000_000L

    private val fractions = intArrayOf(
        64000, 50000, 40000, 32000, 25600, 20000, 16000, 12800, 10000, 8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500,
        400, 320, 250, 200, 160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4,
    )
    private val seconds = doubleArrayOf(
        0.3, 0.4, 0.5, 0.6, 0.8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0, 60.0,
    )
    private val isos = intArrayOf(
        25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000,
        5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600,
    )
    private val angles = doubleArrayOf(5.6, 11.25, 22.5, 45.0, 60.0, 72.0, 90.0, 120.0, 144.0, 172.8, 180.0, 216.0, 270.0, 360.0)

    /** Shutter times in nanoseconds the sensor can do, fastest first. Its own longest is always among them. */
    fun shutters(minNs: Long, maxNs: Long): List<Long> {
        val marked = (fractions.map { SECOND / it } + seconds.map { (it * SECOND).roundToLong() }).filter { it in minNs..maxNs }
        // A sensor that stops at 15.8 s should offer 15.8 s.
        val last = marked.lastOrNull() ?: return listOf(minNs, maxNs).distinct()
        return if (maxNs > last * 1.02) marked + maxNs else marked
    }

    /** Shutter times for filming at [fps]: no longer than a frame, the film makers' angles among them. */
    fun filmShutters(minNs: Long, fps: Int): List<Long> {
        val frame = SECOND / fps
        return (fractions.map { SECOND / it } + listOf(48, 96).map { SECOND / it } + frame).filter { it in minNs..frame }.distinct().sorted()
    }

    /** Shutter angles as times at [fps], smallest first. */
    fun angles(minNs: Long, fps: Int): List<Long> = angles.map { angleToNs(it, fps) }.filter { it >= minNs }

    fun angleToNs(degrees: Double, fps: Int): Long = (degrees / 360 * SECOND / fps).roundToLong()

    fun formatAngle(ns: Long, fps: Int): String {
        val a = ns.toDouble() * fps / SECOND * 360
        val near = angles.minBy { abs(it - a) }
        return "${plain(if (abs(near - a) < 0.5) near else a, 1)}°"
    }

    /** Sensitivities the sensor can do; its own lowest and highest are always among them. */
    fun sensitivities(min: Int, max: Int): List<Int> = (isos.filter { it in min..max } + min + max).distinct().sorted()

    fun nearest(options: List<Number>, value: Number): Int =
        options.indices.minByOrNull { abs(log2(options[it].toDouble() / value.toDouble().coerceAtLeast(1e-9))) } ?: 0

    fun formatShutter(ns: Long): String {
        val s = ns.toDouble() / SECOND
        if (s >= 0.29) return "${plain(s, 1)} s"
        val d = 1 / s
        if (abs(d - 48) < 0.5 || abs(d - 96) < 0.5 || abs(d - 24) < 0.3 || abs(d - 120) < 0.8 || abs(d - 240) < 1.5) return "1/${d.roundToInt()}"
        val marked = fractions.minBy { abs(log2(it / d)) }
        // A metered time falls between marks; show the mark it is on, or round it to two figures.
        return "1/${if (abs(marked / d - 1) < 0.03) marked else roundTwo(d)}"
    }

    private fun roundTwo(v: Double): Int {
        var m = 1.0
        while (v / m >= 100) m *= 10
        return ((v / m).roundToInt() * m).toInt().coerceAtLeast(1)
    }

    /** "+0.7", "−1", "0". Uses a true minus sign. */
    fun formatEv(ev: Double): String {
        val r = (ev * 10).roundToInt() / 10.0
        return if (r > 0) "+${plain(r, 1)}" else if (r < 0) "\u2212${plain(-r, 1)}" else "0"
    }

    /** [v] to at most [places] decimals, without needless zeros. */
    fun plain(v: Double, places: Int): String =
        String.format(Locale.ROOT, "%.${places}f", v).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }
}
