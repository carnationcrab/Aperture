package com.carnationcrab.aperture.camera

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.util.Log
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Moskva
import com.carnationcrab.aperture.core.Negative
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.pow

/** How a Moskva would print what is seen: [stops] over- or underexposed, to a tenth. */
data class Print(val film: Emulsion, val negative: Negative, val stop: Double, val stops: Float = 0f)

/** What is drawn over the preview by the shader itself. */
data class Aids(
    /** Colour of edges in focus, or null for none. */
    val peaking: Int? = null,
    /** Brightness from which stripes are drawn, 0–1 as displayed, or null for none. */
    val zebra: Float? = null,
    val falseColour: Boolean = false,
    /** Magnification for focusing by hand; 1 shows the whole frame. */
    val loupe: Float = 1f,
    /** Centre of the loupe, 0–1 from the top left. */
    val loupeX: Float = 0.5f,
    val loupeY: Float = 0.5f,
    /** Brightening for an exposure longer than the preview can run at. */
    val gainStops: Float = 0f,
    val saturation: Float = 1f,
    /** The Moskva's film and dark corners, or null for the picture as it is. */
    val print: Print? = null,
)

/** The picture's brightness, measured on a copy [WIDTH] by [HEIGHT] pixels, rows from the top. */
class Reading(val red: IntArray, val green: IntArray, val blue: IntArray, private val pixels: ByteArray) {
    val peak: Int = maxOf(red.peak(), green.peak(), blue.peak())

    /** Linear light, 0–1. */
    val luma: FloatArray = FloatArray(WIDTH * HEIGHT) { i -> (0.2126f * linear(i, 0) + 0.7152f * linear(i, 1) + 0.0722f * linear(i, 2)) }

    // The end bins hold everything clipped and would flatten the rest of the curve.
    private fun IntArray.peak() = (1 until size - 1).maxOf { this[it] }.coerceAtLeast(1)
    private fun linear(i: Int, channel: Int) = LINEAR[pixels[i * 4 + channel].toInt() and 255]

    /** Brightness as displayed, 0–255. */
    fun tone(col: Int, row: Int): Int {
        val i = (row * WIDTH + col) * 4
        return ((pixels[i].toInt() and 255) * 54 + (pixels[i + 1].toInt() and 255) * 183 + (pixels[i + 2].toInt() and 255) * 19) shr 8
    }

    /** Mean linear red, green and blue around a point, 0–1 from the top left. */
    fun colourAt(x: Float, y: Float): DoubleArray {
        val sum = DoubleArray(3)
        val cx = (x * WIDTH).toInt().coerceIn(3, WIDTH - 4)
        val cy = (y * HEIGHT).toInt().coerceIn(3, HEIGHT - 4)
        for (row in cy - 3..cy + 3) for (col in cx - 3..cx + 3) for (c in 0..2) sum[c] += linear(row * WIDTH + col, c).toDouble()
        return DoubleArray(3) { sum[it] / 49 }
    }

    companion object {
        const val BINS = 64
        const val WIDTH = 72
        const val HEIGHT = 96
        private val LINEAR = FloatArray(256) { (it / 255f).pow(2.2f) }
    }
}

/**
 * Draws the camera's preview and measures it. Doing both on the GPU leaves the camera with a single preview
 * stream, so RAW and JPEG can always be configured beside it.
 */
class PreviewRenderer(
    private val onTexture: (SurfaceTexture) -> Unit,
    private val onFrame: () -> Unit,
    private val onReading: (Reading) -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var aids = Aids()

    private var texture: SurfaceTexture? = null
    private var textureId = 0
    private var program = 0
    private var target = 0
    private var table = 0
    private var loaded: Print? = null
    private var width = 1
    private var height = 1
    private val matrix = FloatArray(16)
    private var lastReading = 0L
    private val pixels = ByteBuffer.allocateDirect(MW * MH * 4).order(ByteOrder.nativeOrder())
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0)
    }
    private val uniforms = HashMap<String, Int>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        uniforms.clear()
        program = link(VERTEX, FRAGMENT)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        textureId = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        for ((k, v) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, v)
        GLES20.glGenTextures(1, ids, 0)
        table = ids[0]
        loaded = null
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, table)
        for ((k, v) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
        target = meterTarget()
        texture?.release()
        texture = SurfaceTexture(textureId).also { t ->
            t.setOnFrameAvailableListener { onFrame() }
            onTexture(t)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w
        height = h
    }

    override fun onDrawFrame(gl: GL10?) {
        val t = texture ?: return
        t.updateTexImage()
        t.getTransformMatrix(matrix)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (t.timestamp == 0L) return
        draw(aids, width, height)

        val now = SystemClock.uptimeMillis()
        if (now - lastReading >= READING_MS) {
            lastReading = now
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
            draw(Aids(), MW, MH)
            pixels.rewind()
            GLES20.glReadPixels(0, 0, MW, MH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            onReading(read())
        }
    }

    private fun draw(a: Aids, w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(at("tex"), 0)
        GLES20.glUniformMatrix4fv(at("matrix"), 1, false, matrix, 0)
        GLES20.glUniform2f(at("texel"), 1f / w, 1f / h)
        GLES20.glUniform1f(at("gain"), 2f.pow(a.gainStops))
        val peak = a.peaking ?: 0
        GLES20.glUniform4f(at("peaking"), (peak shr 16 and 255) / 255f, (peak shr 8 and 255) / 255f, (peak and 255) / 255f, if (a.peaking != null) 1f else 0f)
        GLES20.glUniform1f(at("zebra"), a.zebra ?: 2f)
        GLES20.glUniform1f(at("saturation"), a.saturation)
        val film = a.print
        GLES20.glUniform1f(at("film"), if (film == null) 0f else if (film.film.colour) 2f else 1f)
        // Always its own unit: two kinds of picture may not share one.
        GLES20.glUniform1i(at("print"), 1)
        if (film != null) {
            load(film)
            GLES20.glUniform3f(at("sees"), film.film.sees[0].toFloat(), film.film.sees[1].toFloat(), film.film.sees[2].toFloat())
            val long = if (film.negative == Negative.SIX_NINE) 84f else 56f * 4 / 3
            GLES20.glUniform3f(at("frame"), long * 3 / 4, long, Moskva.Lens(film.stop).open.toFloat())
        }
        GLES20.glUniform1f(at("falseColour"), if (a.falseColour) 1f else 0f)
        GLES20.glUniform1f(at("loupe"), a.loupe)
        GLES20.glUniform2f(at("centre"), a.loupeX, 1 - a.loupeY)
        val position = GLES20.glGetAttribLocation(program, "position")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
    }

    private fun load(p: Print) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, table)
        if (loaded?.let { it.film == p.film && it.stops == p.stops } != true) {
            loaded = p
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 256, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(p.film.finder(p.stops.toDouble())))
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    private fun at(name: String) = uniforms.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }

    private fun read(): Reading {
        val counts = Array(3) { IntArray(Reading.BINS) }
        val upright = ByteArray(MW * MH * 4)
        for (y in 0 until MH) {
            // The GPU reads from the bottom.
            pixels.position((MH - 1 - y) * MW * 4)
            pixels.get(upright, y * MW * 4, MW * 4)
        }
        for (i in 0 until MW * MH) for (c in 0..2) counts[c][(upright[i * 4 + c].toInt() and 255) * Reading.BINS / 256]++
        return Reading(counts[0], counts[1], counts[2], upright)
    }

    private fun meterTarget(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, MW, MH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        val buffer = IntArray(1)
        GLES20.glGenFramebuffers(1, buffer, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, buffer[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, ids[0], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return buffer[0]
    }

    private fun link(vertex: String, fragment: String): Int {
        val p = GLES20.glCreateProgram()
        for ((type, source) in listOf(GLES20.GL_VERTEX_SHADER to vertex, GLES20.GL_FRAGMENT_SHADER to fragment)) {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, source)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) Log.e("PreviewRenderer", GLES20.glGetShaderInfoLog(s))
            GLES20.glAttachShader(p, s)
        }
        GLES20.glLinkProgram(p)
        return p
    }

    private companion object {
        const val MW = Reading.WIDTH
        const val MH = Reading.HEIGHT
        const val READING_MS = 100L

        const val VERTEX = """
attribute vec4 position;
varying vec2 at;
void main() {
    gl_Position = position;
    at = position.xy * 0.5 + 0.5;
}"""

        const val FRAGMENT = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 at;
uniform samplerExternalOES tex;
uniform mat4 matrix;
uniform vec2 texel;
uniform vec2 centre;
uniform float gain;
uniform vec4 peaking;
uniform float zebra;
uniform float saturation;
uniform float falseColour;
uniform float film;
uniform sampler2D print;
uniform vec3 sees;
uniform vec3 frame;
uniform float loupe;

vec3 look(vec2 p) {
    vec2 q = centre + (p - centre) / loupe;
    return texture2D(tex, (matrix * vec4(clamp(q, 0.0, 1.0), 0.0, 1.0)).xy).rgb;
}
float luma(vec2 p) { return dot(look(p), vec3(0.2126, 0.7152, 0.0722)); }

// Exposure by colour, as film monitors show it: purple crushed, blue deep, green middle grey, pink skin, yellow nearly
// gone, red gone. Everything between stays grey.
vec3 zones(float v) {
    if (v < 0.03) return vec3(0.35, 0.10, 0.55);
    if (v < 0.10) return vec3(0.10, 0.30, 0.80);
    if (v > 0.42 && v < 0.49) return vec3(0.20, 0.65, 0.25);
    if (v > 0.60 && v < 0.67) return vec3(0.95, 0.60, 0.65);
    if (v > 0.98) return vec3(0.90, 0.10, 0.08);
    if (v > 0.93) return vec3(0.98, 0.85, 0.15);
    return vec3(v);
}

void main() {
    vec3 c = look(at);
    vec3 shown = c;
    if (gain != 1.0 || saturation != 1.0) {
        vec3 light = pow(c, vec3(2.2)) * gain;
        light = mix(vec3(dot(light, vec3(0.2126, 0.7152, 0.0722))), light, saturation);
        shown = pow(clamp(light, 0.0, 1.0), vec3(1.0 / 2.2));
    }
    if (film > 0.5) {
        vec3 light = pow(shown, vec3(2.2));
        if (loupe == 1.0) {
            // As the lens leaves it: darker towards the corners, more so wide open. Millimetres on the negative.
            float r = length((at - 0.5) * frame.xy);
            float natural = 1.0 / (1.0 + r * r / 11025.0);
            float edge = min(r / 50.478, 1.2);
            light *= natural * natural * (1.0 - 0.5 * frame.z * edge * edge * edge);
        }
        if (film < 1.5) light = vec3(dot(light, sees));
        vec3 v = pow(clamp(light, 0.0, 1.0), vec3(1.0 / 2.2)) * (255.0 / 256.0) + 0.5 / 256.0;
        shown = vec3(texture2D(print, vec2(v.r, 0.5)).r, texture2D(print, vec2(v.g, 0.5)).g, texture2D(print, vec2(v.b, 0.5)).b);
    }
    if (falseColour > 0.5) shown = zones(dot(shown, vec3(0.2126, 0.7152, 0.0722)));
    if (max(shown.r, max(shown.g, shown.b)) > zebra) {
        float stripe = step(0.5, fract((gl_FragCoord.x + gl_FragCoord.y) / 18.0));
        shown = mix(vec3(0.05), shown, stripe);
    }
    if (peaking.a > 0.5) {
        vec2 d = texel * 1.5;
        float gx = luma(at + vec2(d.x, 0.0)) - luma(at - vec2(d.x, 0.0));
        float gy = luma(at + vec2(0.0, d.y)) - luma(at - vec2(0.0, d.y));
        float edge = smoothstep(0.10, 0.22, length(vec2(gx, gy)));
        shown = mix(shown, peaking.rgb, edge);
    }
    gl_FragColor = vec4(shown, 1.0);
}"""
    }
}
