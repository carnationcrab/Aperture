package com.carnationcrab.aperture.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.stream.IntStream

/** How the frames of a long exposure are put together. */
enum class Blend {
    /** Like one long exposure: movement blurs and noise falls. */
    AVERAGE,

    /** Every pixel keeps its brightest moment: light trails, stars, fireworks. */
    LIGHTEN,
}

/** Adds up frames of equal size, 8 or 16 bits to a sample. */
class Stack(val width: Int, val height: Int, private val wide: Boolean, private val blend: Blend) {
    private val total = IntArray(width * height)
    private var brightest: ByteArray? = null
    var frames = 0
        private set

    /**
     * A plane as the camera hands it over: rows [rowStride] bytes apart, samples [pixelStride] bytes apart.
     * Colour at half size comes with the picture's [light] at full size: when lightening, a pixel takes the colour
     * of its brightest moment, not the strongest of each colour, which would be one that was never there.
     */
    fun add(plane: ByteBuffer, rowStride: Int, pixelStride: Int, light: ByteBuffer? = null, lightStride: Int = 0) {
        val source = plane.duplicate().order(ByteOrder.nativeOrder())
        val guide = light?.takeIf { blend == Blend.LIGHTEN }?.duplicate()
        val record = if (guide == null) null else brightest ?: ByteArray(total.size).also { brightest = it }
        val first = frames == 0
        IntStream.range(0, BANDS).parallel().forEach { band ->
            val row = ByteArray(minOf(rowStride, (width - 1) * pixelStride + if (wide) 2 else 1))
            val from = source.duplicate()
            val lit = guide?.duplicate()
            val lightRow = ByteArray(if (guide == null) 0 else minOf(lightStride, width * 2))
            for (y in height * band / BANDS until height * (band + 1) / BANDS) {
                from.position(y * rowStride)
                from.get(row)
                lit?.position(y * 2 * lightStride)
                lit?.get(lightRow)
                val at = y * width
                for (x in 0 until width) {
                    val i = x * pixelStride
                    // Sensor samples are little-endian, as every phone this runs on is.
                    val v = if (wide) (row[i].toInt() and 255) or ((row[i + 1].toInt() and 255) shl 8) else row[i].toInt() and 255
                    if (record != null) {
                        val l = lightRow[x * 2].toInt() and 255
                        if (first || l > (record[at + x].toInt() and 255)) {
                            record[at + x] = l.toByte()
                            total[at + x] = v
                        }
                    } else if (blend == Blend.AVERAGE) total[at + x] += v else if (v > total[at + x]) total[at + x] = v
                }
            }
        }
        frames++
    }

    private fun sample(i: Int): Int = if (blend == Blend.AVERAGE && frames > 1) (total[i] + frames / 2) / frames else total[i]

    /** The result, two bytes to a sample, packed, ready for a DNG. */
    fun wide(): ByteBuffer {
        val out = ByteBuffer.allocateDirect(total.size * 2).order(ByteOrder.nativeOrder())
        val shorts = out.asShortBuffer()
        val row = ShortArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) row[x] = sample(y * width + x).toShort()
            shorts.put(row)
        }
        return out
    }

    /** Writes the result into [out] from [offset], samples [stride] apart. */
    fun into(out: ByteArray, offset: Int, stride: Int) {
        for (i in total.indices) out[offset + i * stride] = sample(i).toByte()
    }

    private companion object {
        const val BANDS = 8
    }
}
