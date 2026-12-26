package com.carnationcrab.aperture.core

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** One picture of a series that differs only in focus: brightness by rows, and where the lens stood, in dioptres. */
class Sweep(val dioptres: Double, val luma: ByteArray)

/** How far away each part of a picture is, in dioptres, on a grid [width] by [height]. */
class Relief(val width: Int, val height: Int, val dioptres: FloatArray, /** Share of it that was measured rather than filled in. */ val known: Float)

/**
 * Distance from focus. Each part of a scene is sharpest in the picture focused nearest to it, so a quick sweep of the
 * lens tells how far away everything is. A phone's lens blurs little, but enough to measure.
 */
object Distances {
    private const val CELL = 16

    fun measure(sweep: List<Sweep>, width: Int, height: Int): Relief {
        require(sweep.isNotEmpty() && sweep.all { it.luma.size >= width * height })
        val order = sweep.sortedBy { it.dioptres }
        val cols = width / CELL
        val rows = height / CELL
        val reference = small(order[order.size / 2].luma, width, height)
        val sharpness = order.map { s ->
            val (dx, dy) = shift(reference, small(s.luma, width, height), width / 8, height / 8)
            soften(energy(s.luma, width, height, cols, rows, dx * 8, dy * 8), cols, rows)
        }
        val at = FloatArray(cols * rows)
        val trust = FloatArray(cols * rows)
        for (i in at.indices) {
            val m = FloatArray(order.size) { sharpness[it][i] }
            val best = m.indices.maxBy { m[it] }
            val least = m.min()
            // Flat walls and sky are as sharp in every picture; noise alone gives a few parts in a hundred.
            val contrast = (m[best] - least) / (m[best] + 1f)
            trust[i] = ((contrast - 0.12f) / 0.25f).coerceIn(0f, 1f) * (m[best] / (m[best] + 6f))
            at[i] = peak(order, m, best)
        }
        val filled = fill(at, trust, cols, rows)
        val guide = small(order[order.size / 2].luma, width, height)
        return Relief(width / 8, height / 8, follow(filled, trust, cols, rows, guide, width / 8, height / 8), trust.count { it > 0.3f } / trust.size.toFloat())
    }

    /** Between two pictures of the series, where a curve through the sharpest and its neighbours has its top. */
    private fun peak(order: List<Sweep>, m: FloatArray, best: Int): Float {
        val x1 = order[best].dioptres
        if (best == 0 || best == m.size - 1) return x1.toFloat()
        val x0 = order[best - 1].dioptres
        val x2 = order[best + 1].dioptres
        val y0 = ln(m[best - 1] + 1.0)
        val y1 = ln(m[best] + 1.0)
        val y2 = ln(m[best + 1] + 1.0)
        val d = (x1 - x0) * (y1 - y2) - (x1 - x2) * (y1 - y0)
        if (abs(d) < 1e-9) return x1.toFloat()
        return (x1 - 0.5 * ((x1 - x0) * (x1 - x0) * (y1 - y2) - (x1 - x2) * (x1 - x2) * (y1 - y0)) / d).coerceIn(x0, x2).toFloat()
    }

    /** Fine detail in each cell, freed of brightness: how much a pixel differs from those beside it. */
    private fun energy(luma: ByteArray, width: Int, height: Int, cols: Int, rows: Int, dx: Int, dy: Int): FloatArray {
        val out = FloatArray(cols * rows)
        IntStream.range(0, rows).parallel().forEach { row ->
            for (col in 0 until cols) {
                var sum = 0L
                var n = 0
                for (y in maxOf(1, row * CELL + dy) until minOf(height - 1, (row + 1) * CELL + dy)) {
                    val line = y * width
                    for (x in maxOf(1, col * CELL + dx) until minOf(width - 1, (col + 1) * CELL + dx)) {
                        val c = 2 * (luma[line + x].toInt() and 255)
                        val h = c - (luma[line + x - 1].toInt() and 255) - (luma[line + x + 1].toInt() and 255)
                        val v = c - (luma[line - width + x].toInt() and 255) - (luma[line + width + x].toInt() and 255)
                        sum += (h * h + v * v).toLong()
                        n++
                    }
                }
                out[row * cols + col] = if (n == 0) 0f else sum.toFloat() / n
            }
        }
        return out
    }

    private fun small(luma: ByteArray, width: Int, height: Int): FloatArray {
        val w = width / 8
        val h = height / 8
        return FloatArray(w * h) { i ->
            var s = 0
            for (y in 0 until 8) for (x in 0 until 8) s += luma[(i / w * 8 + y) * width + i % w * 8 + x].toInt() and 255
            s / 64f
        }
    }

    /** How far a hand moved between two pictures, in eighths of their size. */
    private fun shift(a: FloatArray, b: FloatArray, w: Int, h: Int): Pair<Int, Int> {
        var best = 0 to 0
        var least = Double.MAX_VALUE
        for (dy in -4..4) for (dx in -4..4) {
            var sum = 0.0
            var n = 0
            for (y in 4 until h - 4 step 2) for (x in 4 until w - 4 step 2) {
                sum += abs(a[y * w + x] - b[(y + dy) * w + x + dx])
                n++
            }
            // Without good reason to think otherwise, nothing moved.
            val cost = sum / n + 0.02 * (abs(dx) + abs(dy))
            if (cost < least) { least = cost; best = dx to dy }
        }
        return best
    }

    private fun soften(v: FloatArray, w: Int, h: Int) = FloatArray(v.size) { i ->
        var s = 0f
        var n = 0f
        for (dy in -1..1) for (dx in -1..1) {
            val x = i % w + dx
            val y = i / w + dy
            if (x !in 0 until w || y !in 0 until h) continue
            val k = if (dx == 0 && dy == 0) 4f else if (dx == 0 || dy == 0) 2f else 1f
            s += k * v[y * w + x]
            n += k
        }
        s / n
    }

    /** Spreads what is known into what is not, from ever coarser views of it. */
    private fun fill(at: FloatArray, trust: FloatArray, w: Int, h: Int): FloatArray {
        val known = FloatArray(at.size) { at[it] * trust[it] }
        if (w < 2 || h < 2) {
            val t = trust.sum()
            val mean = if (t > 1e-6f) known.sum() / t else 0f
            return FloatArray(at.size) { mean }
        }
        val cw = (w + 1) / 2
        val ch = (h + 1) / 2
        val sum = FloatArray(cw * ch)
        val weight = FloatArray(cw * ch)
        for (y in 0 until h) for (x in 0 until w) {
            sum[y / 2 * cw + x / 2] += known[y * w + x]
            weight[y / 2 * cw + x / 2] += trust[y * w + x]
        }
        val coarse = fill(FloatArray(sum.size) { if (weight[it] > 1e-6f) sum[it] / weight[it] else 0f }, FloatArray(weight.size) { minOf(1f, weight[it]) }, cw, ch)
        return FloatArray(at.size) { i -> at[i] * trust[i] + between(coarse, cw, ch, (i % w - 0.5f) / 2, (i / w - 0.5f) / 2) * (1 - trust[i]) }
    }

    private fun between(v: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val px = x.coerceIn(0f, w - 1f)
        val py = y.coerceIn(0f, h - 1f)
        val x0 = px.toInt()
        val y0 = py.toInt()
        val x1 = minOf(x0 + 1, w - 1)
        val y1 = minOf(y0 + 1, h - 1)
        val a = v[y0 * w + x0] * (1 - px + x0) + v[y0 * w + x1] * (px - x0)
        val b = v[y1 * w + x0] * (1 - px + x0) + v[y1 * w + x1] * (px - x0)
        return a * (1 - py + y0) + b * (py - y0)
    }

    /** Makes edges in distance follow edges in the picture: neighbours of like brightness are taken to be one thing. */
    private fun follow(v: FloatArray, trust: FloatArray, cols: Int, rows: Int, guide: FloatArray, w: Int, h: Int): FloatArray {
        val shade = FloatArray(cols * rows) { i ->
            val x = (i % cols * 2).coerceAtMost(w - 2)
            val y = (i / cols * 2).coerceAtMost(h - 2)
            (guide[y * w + x] + guide[y * w + x + 1] + guide[(y + 1) * w + x] + guide[(y + 1) * w + x + 1]) / 4
        }
        val out = FloatArray(w * h)
        IntStream.range(0, h).parallel().forEach { y ->
            for (x in 0 until w) {
                val here = guide[y * w + x]
                val cx = x / 2
                val cy = y / 2
                var sum = 0f
                var weight = 1e-6f
                for (dy in -3..3) for (dx in -3..3) {
                    val gx = cx + dx
                    val gy = cy + dy
                    if (gx !in 0 until cols || gy !in 0 until rows) continue
                    val i = gy * cols + gx
                    val d = here - shade[i]
                    val far = (dx * dx + dy * dy) / 6f
                    val k = exp(-far - d * d / 200f) * (0.1f + trust[i])
                    sum += k * v[i]
                    weight += k
                }
                out[y * w + x] = if (weight < 1e-4f) v[minOf(cy, rows - 1) * cols + minOf(cx, cols - 1)] else sum / weight
            }
        }
        return out
    }

    /** Where to focus for a sweep: closer together far away, where a camera like this one is mostly used. */
    val SWEEP = listOf(0.0, 0.15, 0.3, 0.5, 0.8, 1.3, 2.2)

    /**
     * Where to focus to measure round something at [focus] dioptres, with a lens that reaches [closest]. Close up, a
     * hand's breadth matters and the far end of a street does not.
     */
    fun sweep(focus: Double, closest: Double): List<Double> =
        (if (focus <= 1) SWEEP else listOf(0.0, 0.15, 0.35, 0.6, 0.8, 1.25, 1.6).map { it * focus }).filter { it < closest * 0.98 } + if (focus > 1 && focus * 1.6 >= closest * 0.98) listOf(closest) else emptyList()
}
