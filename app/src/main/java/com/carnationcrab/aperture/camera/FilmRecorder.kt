package com.carnationcrab.aperture.camera

import android.location.Location
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import com.carnationcrab.aperture.core.FilmClock
import java.nio.ByteBuffer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How frames are laid out in time. */
sealed interface Pace {
    data object Real : Pace

    /** Every second lasts [times] seconds. */
    data class Slowed(val times: Int) : Pace

    /** One frame after another at [fps], whenever they were taken. */
    data class Even(val fps: Int) : Pace
}

/** Where films go. Asked for another file when one is full. */
interface Reel {
    fun next(): ParcelFileDescriptor
}

/**
 * Encodes what the camera draws on [surface]. The encoder runs as long as the session does, so filming starts
 * on the frame it is asked for. A film is one or more files of at most [FILE_LIMIT] bytes.
 */
class FilmRecorder(size: android.util.Size, private val fps: Int, codec: Codec, bitRate: Int, private val microphone: Microphone) {
    private val thread = HandlerThread("film").apply { start() }
    private val handler = Handler(thread.looper)
    private val mime = if (codec == Codec.AVC) MediaFormat.MIMETYPE_VIDEO_AVC else MediaFormat.MIMETYPE_VIDEO_HEVC
    private val encoder: MediaCodec
    val surface: Surface

    private val lock = Any()
    private var pictureFormat: MediaFormat? = null
    private var take: Take? = null
    @Volatile private var lastOutputAt = 0L

    private val _micros = MutableStateFlow(0L)

    /** Length of the film so far. */
    val micros: StateFlow<Long> = _micros.asStateFlow()

    /** Set when a film had to end by itself: a full phone, or an encoder that gave up. */
    @Volatile var onBroken: ((Exception) -> Unit)? = null

    init {
        val format = MediaFormat.createVideoFormat(mime, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // Frames come out in the order they went in, at once.
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (codec == Codec.HDR) {
                setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.HEVCProfileMain10)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            } else {
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
        }
        val made = MediaCodec.createEncoderByType(mime)
        try {
            made.setCallback(Output(), handler)
            made.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = made.createInputSurface()
            made.start()
        } catch (e: Exception) {
            made.release()
            thread.quitSafely()
            throw e
        }
        encoder = made
    }

    private inner class Output : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            synchronized(lock) { pictureFormat = format }
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            lastOutputAt = System.nanoTime()
            try {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    val buffer = c.getOutputBuffer(index)
                    if (buffer != null) synchronized(lock) { take?.picture(buffer, info) }
                }
            } catch (e: Exception) {
                broken(e)
            } finally {
                runCatching { c.releaseOutputBuffer(index, false) }
            }
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) = broken(e)
    }

    private fun broken(e: Exception) {
        Log.w(TAG, "Film ended early", e)
        val had = synchronized(lock) { take?.let { it.failed = true; true } ?: false }
        if (had) onBroken?.invoke(e)
    }

    /** Whether there will be sound is known at once; the picture follows with the camera's next frame. */
    fun begin(reel: Reel, turn: Int, place: Location?, pace: Pace, sound: Boolean, rawMic: Boolean) {
        val hears = sound && pace == Pace.Real && microphone.start(rawMic)
        val t = Take(reel, turn, place, pace, hears)
        synchronized(lock) { take = t }
        _micros.value = 0
        if (hears) t.sound!!.let { s -> microphone.listener = s::hear }
        keyframe()
    }

    fun pause() = synchronized(lock) { take?.clock?.pause(System.nanoTime() / 1000) }

    fun resume() {
        synchronized(lock) { take?.clock?.resume(System.nanoTime() / 1000) }
        keyframe()
    }

    /** The film ends now, however long it takes to close it. Safe from any thread. */
    fun stopHere() = synchronized(lock) { take?.clock?.stop(System.nanoTime() / 1000) }

    /** Call once the camera no longer draws here. Returns whether anything was filmed. */
    suspend fun end(): Boolean {
        val asked = System.nanoTime()
        // What is still inside the encoder belongs to the film: it has ended once nothing has come out for a while.
        while (System.nanoTime() - asked < 1_500_000_000L && System.nanoTime() - maxOf(lastOutputAt, asked) < 250_000_000L) delay(40)
        microphone.listener = null
        microphone.stop()
        val t = synchronized(lock) { take.also { take = null } } ?: return false
        return t.close()
    }

    private fun keyframe() {
        runCatching { encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    fun release() {
        synchronized(lock) { take.also { take = null } }?.let {
            microphone.listener = null
            microphone.stop()
            it.close()
        }
        runCatching { encoder.stop() }
        encoder.release()
        surface.release()
        thread.quitSafely()
    }

    private class Waiting(val picture: Boolean, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    /** One press of the button to the next. Everything here happens under [lock]. */
    private inner class Take(private val reel: Reel, private val turn: Int, private val place: Location?, private val pace: Pace, hears: Boolean) {
        val sound = if (hears) Sound(this) else null
        var failed = false
        val clock = FilmClock()
        var soundFormat: MediaFormat? = null

        private var muxer: MediaMuxer? = null
        private var file: ParcelFileDescriptor? = null
        private var pictureTrack = -1
        private var soundTrack = -1
        private var running = false
        private val waiting = ArrayDeque<Waiting>()
        private var pauses = 0
        private var needsKey = true
        private var bytes = 0L
        private var frames = 0L
        private var before = 0L
        private var lastPicture = -1L
        private var lastSound = -1L
        private var wrote = false

        fun picture(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            val at = info.presentationTimeUs
            if (failed || !clock.wants(at)) return
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            if (clock.pausesBefore(at) != pauses) {
                pauses = clock.pausesBefore(at)
                needsKey = true
            }
            // After a pause the picture must begin afresh. The key frame asked for may have gone to one left out.
            if (needsKey && !key) return keyframe()
            needsKey = false
            if (key && bytes > FILE_LIMIT) roll()
            if (!clock.started) clock.start(at)
            put(true, data, info)
        }

        fun sound(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            if (!failed && clock.wants(info.presentationTimeUs)) put(false, data, info)
        }

        private fun put(picture: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) {
            if (!running) open()
            if (running) return write(picture, data, info)
            // The first frames wait here until both tracks are known.
            val copy = ByteBuffer.allocateDirect(info.size)
            copy.put(data.duplicate().apply { position(info.offset); limit(info.offset + info.size) }).flip()
            waiting += Waiting(picture, copy, MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) })
        }

        private fun open() {
            val video = pictureFormat ?: return
            if (!clock.started) return
            val audio = soundFormat
            if (sound != null && audio == null) return
            val f = reel.next().also { file = it }
            val m = MediaMuxer(f.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            m.setOrientationHint(turn)
            place?.let { m.setLocation(it.latitude.toFloat(), it.longitude.toFloat()) }
            pictureTrack = m.addTrack(video)
            soundTrack = if (audio != null) m.addTrack(audio) else -1
            m.start()
            running = true
            while (waiting.isNotEmpty()) waiting.removeFirst().let { write(it.picture, it.data, it.info) }
        }

        private fun write(picture: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) {
            val along = clock.place(info.presentationTimeUs) ?: return
            val last = if (picture) lastPicture else lastSound
            val at = when (pace) {
                Pace.Real -> along
                is Pace.Slowed -> along * pace.times
                is Pace.Even -> frames * 1_000_000 / pace.fps
            }.coerceAtLeast(last + 1)
            if (picture) {
                lastPicture = at
                frames++
                _micros.value = before + at
            } else lastSound = at
            muxer!!.writeSampleData(if (picture) pictureTrack else soundTrack, data, MediaCodec.BufferInfo().apply { set(info.offset, info.size, at, info.flags) })
            bytes += info.size
            wrote = true
        }

        /** Ends this file and lets the next picture begin another. */
        private fun roll() {
            finish()
            before += lastPicture
            clock.startAgain()
            bytes = 0
            frames = 0
            lastPicture = -1
            lastSound = -1
        }

        private fun finish() {
            if (running) try {
                muxer?.stop()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Could not close the film", e)
            }
            runCatching { muxer?.release() }
            runCatching { file?.close() }
            muxer = null
            file = null
            running = false
        }

        fun close(): Boolean {
            sound?.release()
            synchronized(lock) {
                // A phone that never delivered a sound format still filmed something.
                if (!running && soundFormat == null && waiting.any { it.picture }) runCatching { openSilent() }
                finish()
            }
            return wrote
        }

        private fun openSilent() {
            val video = pictureFormat ?: return
            val f = reel.next().also { file = it }
            val m = MediaMuxer(f.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            m.setOrientationHint(turn)
            pictureTrack = m.addTrack(video)
            m.start()
            running = true
            while (waiting.isNotEmpty()) waiting.removeFirst().let { if (it.picture) write(true, it.data, it.info) }
        }
    }

    /** Sound to AAC, on the microphone's own thread. */
    private inner class Sound(private val take: Take) {
        private val aac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, Microphone.RATE, 2).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
                    setInteger(MediaFormat.KEY_AAC_PROFILE, CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Microphone.CHUNK * 4)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            start()
        }
        private val info = MediaCodec.BufferInfo()
        private var gone = false

        @Synchronized fun hear(samples: ShortArray, count: Int, atNs: Long) {
            if (gone) return
            try {
                val i = aac.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    aac.getInputBuffer(i)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().put(samples, 0, count)
                    aac.queueInputBuffer(i, 0, count * 2, atNs / 1000, 0)
                }
                while (true) {
                    val o = aac.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) synchronized(lock) { take.soundFormat = aac.outputFormat }
                    else if (o >= 0) {
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0) synchronized(lock) { take.sound(aac.getOutputBuffer(o)!!, info) }
                        aac.releaseOutputBuffer(o, false)
                    } else break
                }
            } catch (e: Exception) {
                gone = true
                broken(e)
            }
        }

        @Synchronized fun release() {
            gone = true
            runCatching { aac.stop() }
            aac.release()
        }
    }

    companion object {
        private const val TAG = "FilmRecorder"

        /** Files larger than 4 GB trouble some players and cards. */
        const val FILE_LIMIT = 3_800_000_000L

        /** Whether this phone can encode [codec] at this size and rate. */
        fun can(codec: Codec, size: FilmSize, fps: Int): Boolean {
            val mime = if (codec == Codec.AVC) MediaFormat.MIMETYPE_VIDEO_AVC else MediaFormat.MIMETYPE_VIDEO_HEVC
            return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                if (!info.isEncoder || mime !in info.supportedTypes) return@any false
                val c = info.getCapabilitiesForType(mime)
                (codec != Codec.HDR || c.profileLevels.any { it.profile == CodecProfileLevel.HEVCProfileMain10 }) &&
                    c.videoCapabilities?.areSizeAndRateSupported(size.width, size.height, fps.toDouble()) == true
            }
        }
    }
}
