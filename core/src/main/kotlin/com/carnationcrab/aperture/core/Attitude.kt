package com.carnationcrab.aperture.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** How the phone is held, from gravity along its own axes (x right, y up, z out of the screen). */
object Attitude {
    /** Degrees the phone is turned clockwise from upright, or null when it lies too flat to tell. */
    fun roll(x: Float, y: Float, z: Float): Float? {
        val across = hypot(x, y)
        if (across < 2.5f || across < abs(z) * 0.35f) return null
        return Math.toDegrees(atan2(-x.toDouble(), y.toDouble())).toFloat()
    }

    /** Degrees the lens points above (+) or below (−) the horizon. */
    fun pitch(x: Float, y: Float, z: Float): Float = Math.toDegrees(atan2(-z.toDouble(), hypot(x, y).toDouble())).toFloat()

    /** Which way is up in quarter turns clockwise. Holds [current] near the diagonals, so it does not flicker. */
    fun quarter(roll: Float?, current: Int): Int {
        if (roll == null) return current
        val away = abs(wrap(roll - current))
        if (away < 60) return current
        return Math.floorMod((roll / 90f).roundToInt() * 90, 360)
    }

    /** Degrees off level for the nearest way up. */
    fun tilt(roll: Float): Float = wrap(roll - (roll / 90f).roundToInt() * 90f)

    private fun wrap(d: Float): Float {
        var a = d % 360f
        if (a > 180) a -= 360
        if (a <= -180) a += 360
        return a
    }

    /** Clockwise turn that makes the sensor's picture upright. [device] is from [quarter]. */
    fun pictureRotation(sensor: Int, device: Int, front: Boolean): Int =
        Math.floorMod(if (front) sensor - device else sensor + device, 360)

    /**
     * A point on the upright portrait preview (0–1 from the top left) as a point on the sensor (0–1 from its
     * own top left). The front preview is mirrored, as a mirror is.
     */
    fun toSensor(x: Float, y: Float, sensorOrientation: Int, front: Boolean): Pair<Float, Float> {
        val px = if (front) 1 - x else x
        return when (Math.floorMod(sensorOrientation, 360)) {
            90 -> y to 1 - px
            180 -> 1 - px to 1 - y
            270 -> 1 - y to px
            else -> px to y
        }
    }

    /** The other way round from [toSensor]. */
    fun toPreview(x: Float, y: Float, sensorOrientation: Int, front: Boolean): Pair<Float, Float> {
        val (px, py) = when (Math.floorMod(sensorOrientation, 360)) {
            90 -> 1 - y to x
            180 -> 1 - x to 1 - y
            270 -> y to 1 - x
            else -> x to y
        }
        return (if (front) 1 - px else px) to py
    }
}
