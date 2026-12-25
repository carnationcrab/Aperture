package com.carnationcrab.aperture.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES30
import android.util.Log
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Development
import com.carnationcrab.aperture.core.Distances
import com.carnationcrab.aperture.core.Relief
import com.carnationcrab.aperture.core.Sweep
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs

/** Makes a Moskva's print from the phone's picture, on the GPU and away from the screen. One at a time. */
class Darkroom {
    /** A picture as the camera delivered it, and where its lens stood, in dioptres. */
    class Plate(val jpeg: ByteArray, val focus: Double)

    /**
     * [plate] is the picture; [sweep] the same scene focused at other distances, from which distance is measured. The
     * result is a JPEG the way round [plate] was, without EXIF. [plan] is asked once the size is known.
     */
    @Synchronized fun develop(plate: Plate, sweep: List<Plate>, quality: Int, seed: Long, plan: (longPixels: Int) -> Development): ByteArray {
        val shape: Aspect = plan(1).negative.aspect
        val picture = cropped(plate.jpeg, shape, 1)
        val d = plan(maxOf(picture.width, picture.height))
        val relief = if (d.needsDistance && sweep.size >= 2) measured(sweep + plate, shape) else null
        val out = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        // Where nothing could be measured, everything is taken to be where the lens was set.
        val flat = Relief(1, 1, floatArrayOf(d.focus.toFloat()), 0f)
        render(picture, relief?.takeIf { it.known > LEAST_KNOWN } ?: flat, d, seed, out)
        picture.recycle()
        return ByteArrayOutputStream(1 shl 22).also { out.compress(Bitmap.CompressFormat.JPEG, quality, it); out.recycle() }.toByteArray()
    }

    private fun cropped(jpeg: ByteArray, shape: Aspect, smaller: Int): Bitmap {
        val whole = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = smaller }) ?: throw IOException("The picture could not be read")
        val (left, top, w, h) = shape.crop(whole.width, whole.height)
        val part = Bitmap.createBitmap(whole, left, top, w, h)
        if (part !== whole) whole.recycle()
        return part
    }

    private fun measured(plates: List<Plate>, shape: Aspect): Relief {
        var width = 0
        var height = 0
        val lumas = plates.map { p ->
            val b = cropped(p.jpeg, shape, 2)
            // Whole cells only, so that the grid lies over the picture exactly enough.
            width = b.width
            height = b.height
            val row = IntArray(width)
            val luma = ByteArray(width * height)
            for (y in 0 until height) {
                b.getPixels(row, 0, width, 0, y, width, 1)
                for (x in 0 until width) row[x].let { c -> luma[y * width + x] = (((c shr 16 and 255) * 54 + (c shr 8 and 255) * 183 + (c and 255) * 19) shr 8).toByte() }
            }
            b.recycle()
            Sweep(p.focus, luma)
        }
        return Distances.measure(lumas, width, height).also { Log.d(TAG, "Measured ${(it.known * 100).toInt()} % of ${it.width} x ${it.height}: ${it.dioptres.min()} to ${it.dioptres.max()} dioptres") }
    }

    private fun render(picture: Bitmap, relief: Relief, d: Development, seed: Long, out: Bitmap) {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)
        val config = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(
            display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, config, 0, 1, IntArray(1), 0,
        )
        val context = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        val surface = EGL14.eglCreatePbufferSurface(display, config[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        try {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw IOException("No graphics for the darkroom")
            draw(picture, relief, d, seed, out)
        } finally {
            // Everything made in the context goes with it. The display is shared with the screen and stays.
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }

    private fun draw(picture: Bitmap, relief: Relief, d: Development, seed: Long, out: Bitmap) {
        val w = picture.width
        val h = picture.height
        val program = link()
        GLES30.glUseProgram(program)
        fun at(name: String) = GLES30.glGetUniformLocation(program, name)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)

        val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        val software = if (picture.config == Bitmap.Config.ARGB_8888) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
        software.copyPixelsToBuffer(pixels)
        pixels.rewind()
        texture(0, GLES30.GL_LINEAR_MIPMAP_LINEAR, GLES30.GL_LINEAR, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_SRGB8_ALPHA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glUniform1i(at("picture"), 0)

        texture(1, GLES30.GL_LINEAR, GLES30.GL_LINEAR, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG16F, relief.width, relief.height, 0, GLES30.GL_RG, GLES30.GL_FLOAT, floats(defocus(relief, d.focus)))
        GLES30.glUniform1i(at("relief"), 1)

        texture(2, GLES30.GL_NEAREST, GLES30.GL_NEAREST, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R32F, CURVE, 6, 0, GLES30.GL_RED, GLES30.GL_FLOAT, floats(d.film.table(CURVE)))
        GLES30.glUniform1i(at("curves"), 2)

        texture(3, GLES30.GL_LINEAR, GLES30.GL_LINEAR, GLES30.GL_REPEAT)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, NOISE, NOISE, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, noise.rewind())
        GLES30.glUniform1i(at("noise"), 3)

        val random = Random(seed)
        GLES30.glUniform2f(at("size"), w.toFloat(), h.toFloat())
        GLES30.glUniform1f(at("pixelMm"), d.pixelMm.toFloat())
        GLES30.glUniform1f(at("own"), d.own.toFloat())
        GLES30.glUniform1f(at("blur"), d.blur.toFloat())
        GLES30.glUniform1f(at("widest"), d.widest(relief.dioptres.min().toDouble(), relief.dioptres.max().toDouble()).toFloat())
        GLES30.glUniform1f(at("open"), d.lens.open.toFloat())
        GLES30.glUniform3f(at("lines"), d.middleLines.toFloat(), d.rimLines.toFloat(), d.openingLines.toFloat())
        GLES30.glUniform1f(at("stops"), d.stops.toFloat())
        d.film.sees.let { GLES30.glUniform3f(at("sees"), it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) }
        GLES30.glUniform1f(at("mono"), if (d.film.colour) 0f else 1f)
        GLES30.glUniform1f(at("grain"), d.grain.toFloat())
        GLES30.glUniform2f(at("seed"), random.nextFloat(), random.nextFloat())

        val quad = floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        val position = GLES30.glGetAttribLocation(program, "position")
        GLES30.glEnableVertexAttribArray(position)
        GLES30.glVertexAttribPointer(position, 2, GLES30.GL_FLOAT, false, 0, quad)

        // In strips, so that the GPU is never away from the screen for long.
        val target = IntArray(1)
        GLES30.glGenFramebuffers(1, target, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
        texture(4, GLES30.GL_NEAREST, GLES30.GL_NEAREST, GLES30.GL_CLAMP_TO_EDGE)
        val canvas = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_TEXTURE_BINDING_2D, it, 0) }[0]
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, STRIP, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, canvas, 0)
        pixels.rewind()
        for (y in 0 until h step STRIP) {
            val rows = minOf(STRIP, h - y)
            GLES30.glViewport(0, 0, w, rows)
            GLES30.glUniform2f(at("strip"), y.toFloat() / h, rows.toFloat() / h)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            pixels.position(y * w * 4)
            GLES30.glReadPixels(0, 0, w, rows, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        }
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw IOException("The darkroom failed (${Integer.toHexString(error)})")
        pixels.rewind()
        out.copyPixelsFromBuffer(pixels)
    }

    /** Distance and defocus side by side, defocus smoothed a little after it is worked out, never before. */
    private fun defocus(r: Relief, focus: Double) = FloatArray(r.dioptres.size * 2) { i ->
        val at = i / 2
        if (i % 2 == 0) r.dioptres[at] / 4 else {
            var sum = 0.0
            var n = 0
            for (dy in -1..1) for (dx in -1..1) {
                val x = at % r.width + dx
                val y = at / r.width + dy
                if (x in 0 until r.width && y in 0 until r.height) { sum += abs(r.dioptres[y * r.width + x] - focus); n++ }
            }
            (sum / n / 4).toFloat()
        }
    }

    private fun texture(unit: Int, small: Int, large: Int, edge: Int) {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, small)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, large)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, edge)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, edge)
    }

    private fun link(): Int {
        val p = GLES30.glCreateProgram()
        for ((type, source) in listOf(GLES30.GL_VERTEX_SHADER to DarkroomShader.VERTEX, GLES30.GL_FRAGMENT_SHADER to DarkroomShader.FRAGMENT)) {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, source)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw IOException("The darkroom cannot be set up: ${GLES30.glGetShaderInfoLog(s)}")
            GLES30.glAttachShader(p, s)
        }
        GLES30.glLinkProgram(p)
        return p
    }

    private fun floats(v: FloatArray) = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v).rewind() }

    private companion object {
        const val TAG = "Darkroom"
        const val CURVE = 1024
        const val NOISE = 512
        const val STRIP = 256
        const val LEAST_KNOWN = 0.03f

        /** Bell-shaped, an eighth of the range to a deviation. */
        val noise: ByteBuffer by lazy {
            val r = Random(5)
            ByteBuffer.allocateDirect(NOISE * NOISE * 4).apply { repeat(NOISE * NOISE * 4) { put((127.5 + r.nextGaussian() * 255 / 8).toInt().coerceIn(0, 255).toByte()) } }
        }
    }
}
