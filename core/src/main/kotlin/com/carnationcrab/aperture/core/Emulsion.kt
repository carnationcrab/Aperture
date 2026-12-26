package com.carnationcrab.aperture.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow

/**
 * Films this camera was fed with, by their GOST speed. The speeds are documented; curves, colour response and grain
 * are drawn after films of the kind, because no data sheets were found.
 */
enum class Emulsion(
    val label: String,
    val gost: Int,
    val iso: Int,
    val colour: Boolean,
    /** Steepness of the negative. */
    private val gamma: Double,
    /** RMS granularity, in thousandths of density through a 48 \u00B5m hole. */
    val granularity: Double,
    /** How strongly red, green and blue light act on it. */
    val sees: DoubleArray,
) {
    FOTO_32("Foto-32", 32, 40, false, 0.80, 8.0, doubleArrayOf(0.27, 0.40, 0.33)),
    FOTO_65("Foto-65", 65, 80, false, 0.72, 11.0, doubleArrayOf(0.30, 0.38, 0.32)),
    FOTO_130("Foto-130", 130, 160, false, 0.66, 15.0, doubleArrayOf(0.34, 0.36, 0.30)),
    FOTO_250("Foto-250", 250, 320, false, 0.62, 20.0, doubleArrayOf(0.36, 0.35, 0.29)),
    COLOUR_32("CND-32 colour", 32, 40, true, 0.68, 12.0, doubleArrayOf(1.0, 1.0, 1.0));

    /** Density of the negative at [logE], in powers of ten from a middle grey rightly exposed. */
    fun negative(logE: Double, channel: Int = 1): Double {
        // Red holds out a little less and blue a little more, which is what tints old colour in its shadows.
        val steep = gamma * if (!colour) 1.0 else when (channel) { 0 -> 1.06; 1 -> 1.0; else -> 0.93 }
        val toe = 0.16
        val climbed = steep * toe * ln(1 + exp((logE + 1.25) / toe))
        val top = 2.6
        // Bends over towards its greatest density.
        return FOG - 0.25 * ln(exp(-climbed / 0.25) + exp(-top / 0.25))
    }

    /** What a print on ordinary paper reflects, 0–1, where the negative has [density]. */
    fun print(density: Double, channel: Int = 1): Double {
        val grey = negative(0.0, channel)
        val light = grey - density + greyLight
        val dark = PAPER / (1 + exp(-CONTRAST * light))
        return 10.0.pow(-(dark - LEAST)).coerceIn(0.0, 1.0)
    }

    companion object {
        private const val FOG = 0.12
        /** Greatest and least density of the paper, and its grade. */
        private const val PAPER = 2.05
        private const val LEAST = 0.045
        private const val CONTRAST = 4.2
        const val MIDDLE = 0.18

        /** Printed so that a middle grey stays one. */
        private val greyLight = -ln(PAPER / (-log10(MIDDLE) + LEAST) - 1) / CONTRAST

        /** Density noise in one pixel [pixelMm] wide: grain averages out over area. */
        fun noise(granularity: Double, pixelMm: Double): Double = granularity / 1000 * kotlin.math.sqrt(Math.PI / 4) * 0.048 / pixelMm
    }

    /**
     * Two curves for each of three colours as rows of a table: the first three from [LOG_LOW]..[LOG_HIGH] to density,
     * the last three from density 0..3 to a displayed value (sRGB).
     */
    fun table(width: Int): FloatArray = FloatArray(width * 6) { i ->
        val x = (i % width) / (width - 1.0)
        val channel = i / width % 3
        if (i / width < 3) negative(LOG_LOW + x * (LOG_HIGH - LOG_LOW), channel).toFloat()
        else print(x * 3, channel).let { if (it <= 0.0031308) 12.92 * it else 1.055 * it.pow(1 / 2.4) - 0.055 }.toFloat()
    }

    /** For a finder: displayed values 0–255 of red, green and blue to those of the print, [stops] over- or underexposed. */
    fun finder(stops: Double): ByteArray = ByteArray(256 * 4) { i ->
        val linear = (i / 4 / 255.0).pow(2.2)
        if (i % 4 == 3) -1 else (seen(linear, stops, i % 4).pow(1 / 2.2) * 255).toInt().coerceIn(0, 255).toByte()
    }

    /** What a grey of [linear] light looks like in the print, 0–1 linear, [stops] over- or underexposed. */
    fun seen(linear: Double, stops: Double = 0.0, channel: Int = 1): Double = print(negative(log10(linear.coerceAtLeast(1e-6) / MIDDLE) + stops * log10(2.0), channel), channel)
}

const val LOG_LOW = -4.0
const val LOG_HIGH = 3.0
