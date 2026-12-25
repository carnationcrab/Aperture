package com.carnationcrab.aperture.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.util.Log
import com.carnationcrab.aperture.core.SoundClock
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Peaks of the last moment, 0–1, left and right. */
data class Levels(val left: Float = 0f, val right: Float = 0f)

/** The microphone in stereo at 48 kHz, on its own thread. Runs only while filming or while its level is on show. */
class Microphone {
    private val _levels = MutableStateFlow<Levels?>(null)

    /** Null while it is off. */
    val levels: StateFlow<Levels?> = _levels.asStateFlow()

    @Volatile var gain = 1f
        private set

    /** Receives samples, how many, and when the first was heard, on the monotonic clock. */
    @Volatile var listener: ((ShortArray, Int, Long) -> Unit)? = null

    private var thread: Thread? = null
    @Volatile private var running = false
    private var raw = false

    fun setGain(decibels: Int) { gain = 10f.pow(decibels / 20f) }

    /** Whether it is running afterwards. [unprocessed] skips the phone's own levelling and noise reduction. */
    @SuppressLint("MissingPermission") // A refusal arrives as an exception, and the film is then silent.
    @Synchronized fun start(unprocessed: Boolean): Boolean {
        if (running && raw == unprocessed) return true
        stop()
        raw = unprocessed
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.CAMCORDER)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                .setBufferSizeInBytes(maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT), RATE))
                .build().also { it.startRecording() }
        } catch (e: Exception) {
            Log.w(TAG, "No microphone", e)
            return false
        }
        running = true
        thread = Thread({ listen(record) }, "microphone").apply { priority = Thread.MAX_PRIORITY; start() }
        return true
    }

    @Synchronized fun stop() {
        running = false
        thread?.join(500)
        thread = null
        _levels.value = null
    }

    private fun listen(record: AudioRecord) {
        val chunk = ShortArray(CHUNK * 2)
        val stamp = AudioTimestamp()
        val clock = SoundClock(RATE)
        var heard = 0L
        try {
            while (running) {
                val n = record.read(chunk, 0, chunk.size)
                if (n <= 0) break
                var left = 0
                var right = 0
                val g = gain
                for (i in 0 until n) {
                    if (g != 1f) chunk[i] = (chunk[i] * g).toInt().coerceIn(-32768, 32767).toShort()
                    val v = abs(chunk[i].toInt())
                    if (i and 1 == 0) { if (v > left) left = v } else if (v > right) right = v
                }
                // Falls slowly, so a peak can be read.
                val before = _levels.value ?: Levels()
                _levels.value = Levels(maxOf(left / 32768f, before.left * 0.86f), maxOf(right / 32768f, before.right * 0.86f))
                val known = record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                val at = clock.next(n / 2, System.nanoTime(), if (known) stamp.nanoTime + (heard - stamp.framePosition) * 1_000_000_000L / RATE else null)
                heard += n / 2
                listener?.invoke(chunk, n, at)
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }

    companion object {
        const val RATE = 48_000
        const val CHUNK = 1024
        private const val TAG = "Microphone"
    }
}
