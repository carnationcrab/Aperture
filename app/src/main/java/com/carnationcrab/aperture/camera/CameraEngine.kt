package com.carnationcrab.aperture.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.location.Location
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Rational
import android.util.Size
import android.view.Surface
import androidx.exifinterface.media.ExifInterface
import com.carnationcrab.aperture.core.Attitude
import com.carnationcrab.aperture.core.Blend
import com.carnationcrab.aperture.core.Curves
import com.carnationcrab.aperture.core.GreyCard
import com.carnationcrab.aperture.core.Mat3
import com.carnationcrab.aperture.core.Meter
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Pattern
import com.carnationcrab.aperture.core.Stack
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.core.WhiteBalance
import com.carnationcrab.aperture.core.saturation
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Everything said to the camera, on one thread. [patience] stretches how long an answer is waited for: Android's
 * emulator needs it, a phone does not.
 */
class CameraEngine(context: Context, private val microphone: Microphone, private val patience: Int = if (Build.HARDWARE == "ranchu") 10 else 1) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val dispatcher = handler.asCoroutineDispatcher()

    val lenses: List<Lens> by lazy { Lens.all(manager) }

    private val _status = MutableStateFlow<Status>(Status.Off)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _telemetry = MutableStateFlow(Telemetry())
    val telemetry: StateFlow<Telemetry> = _telemetry.asStateFlow()

    /** Written into pictures when known. */
    @Volatile var place: Location? = null

    /** Receives luminance for reading codes, row by row, in [Mode.SCAN]. */
    @Volatile var onScan: ((ByteArray, Int, Int) -> Unit)? = null

    /** What one session writes. */
    private data class Route(
        val direct: Boolean,
        val format: Format? = null,
        val yuv: Boolean = false,
        val raw: Boolean = false,
        val full: Boolean = false,
        val film: Boolean = false,
        val hdr: Boolean = false,
        val scan: Boolean = false,
    )

    private var lens: Lens? = null
    private var setup = Setup()
    private var manner = Manner()
    private var controls = Controls()
    private var texture: SurfaceTexture? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var phoneSession: CameraExtensionSession? = null
    private var route: Route? = null
    private var preview: Surface? = null
    private var pictures: Tray? = null
    private var raws: Tray? = null
    private var scans: ImageReader? = null
    @Volatile var recorder: FilmRecorder? = null
        private set

    /** Rises with every open, close and reconfiguration; late callbacks from before are recognised by it. */
    private var generation = 0

    /** Shutter and ISO while this app sets them. */
    private var manual: Metering.Exposure? = null
    private var lastAuto: Metering.Exposure? = null
    private var lastColour: WhiteBalance.Setting? = null
    private var heldColour: WhiteBalance.Setting? = null
    private var lastResult: TotalCaptureResult? = null
    private var lastReading: Reading? = null
    private var lastShownAt = 0L
    private var watchers = mutableListOf<(TotalCaptureResult) -> Boolean>()

    /** Pictures whose exposure has begun, by when it did; those asked for and not yet begun; and images that came too soon. */
    private val expected = LinkedHashMap<Long, Expected>()
    private val coming = mutableListOf<Expected>()
    private val early = mutableListOf<Early>()
    private var submitted = 0
    private var filming = false
    private var stacking = false
    private var longest = 0L

    /** Frames nobody wants any more are still being exposed. */
    private var runningOut = false
    private var outs = 0
    private var flashing = false
    private var measuring = false
    private var face: Face? = null

    /** Something asked for while pictures were still on their way. */
    private var next: (() -> Unit)? = null

    fun start(lens: Lens, texture: SurfaceTexture, setup: Setup, manner: Manner, controls: Controls) = post {
        _status.value = Status.Starting
        settled {
            val sameCamera = device != null && device?.id == lens.openId
            this.lens = lens
            this.texture = texture
            this.setup = setup
            this.manner = manner
            this.controls = controls
            manual = null
            lastAuto = null
            lastColour = null
            heldColour = null
            face = null
            if (sameCamera) configure() else {
                shut()
                open()
            }
        }
    }

    fun update(controls: Controls, manner: Manner) = post {
        val before = this.controls
        this.controls = controls
        this.manner = manner
        settleExposure()
        repeat()
        if (controls.focus == null && controls.point != null && (controls.point != before.point || controls.focusLocked && !before.focusLocked)) focusOnce()
    }

    /** Brightness of the preview, several times a second. Drives the exposure this app sets, and the meter. */
    fun onReading(reading: Reading) = post {
        lastReading = reading
        val limits = limits() ?: return@post
        val at = controls.meteredAt
        val seen = Meter.deviation(reading.luma, Reading.WIDTH, manner.pattern, at?.x ?: 0.5f, at?.y ?: 0.5f)
        val now = manual
        if (now == null) {
            _telemetry.value = _telemetry.value.copy(meter = seen, gainStops = 0.0)
            return@post
        }
        val shortfall = if (setup.mode == Mode.VIDEO) 0.0 else Metering.preview(now, limits).shortfallStops
        val deviation = seen + shortfall
        if (!controls.exposureLocked && !stacking && submitted == 0) {
            val next = Metering.step(now, deviation - controls.ev, controls.shutterNs != null, controls.iso != null, limits, caps())
            if (next != now) {
                manual = next
                repeat()
            }
        }
        _telemetry.value = _telemetry.value.copy(meter = deviation, gainStops = shortfall)
    }

    fun stop() = post {
        settled {
            shut()
            texture = null
            _status.value = Status.Off
        }
    }

    fun release() {
        stop()
        thread.quitSafely()
    }

    private fun post(block: () -> Unit) {
        handler.post { guarded(block) }
    }

    private fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: CameraAccessException) {
            Log.w(TAG, "Camera access", e)
            fail(e.reason)
        } catch (e: IllegalStateException) {
            // The camera went away between being asked and answering; its callback reports it.
            Log.w(TAG, "Camera closed", e)
        }
    }

    /** Pictures already taken are waited for; closing the session would throw them away. */
    private fun settled(then: () -> Unit) {
        val waited = next != null
        next = then
        if (idle()) return runNext()
        runCatching { session?.stopRepeating() }
        if (!waited) handler.postDelayed({ guarded(::runNext) }, SETTLE_MS * patience + (if (runningOut) PIPELINE else 1) * patience * (maxOf(longest, manual?.timeNs ?: 0) / 1_000_000))
    }

    private fun runNext() {
        val n = next ?: return
        next = null
        n()
    }

    private fun fail(reason: Int) {
        shut()
        _status.value = Status.Failed(
            when (reason) {
                CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> Status.Reason.IN_USE
                CameraAccessException.CAMERA_DISABLED -> Status.Reason.DISABLED
                else -> Status.Reason.BROKEN
            },
        )
    }

    private fun shut() {
        generation++
        watchers.clear()
        closeSession()
        device?.close()
        device = null
    }

    private fun closeSession() {
        (expected.values + coming).forEach { it.fail(CaptureException("The camera stopped")) }
        expected.clear()
        coming.clear()
        // Nobody waits for these any more; this only gives their memory back.
        early.toList().also { early.clear() }.forEach { it.use(null) }
        submitted = 0
        runningOut = false
        filming = false
        session?.close()
        session = null
        phoneSession?.close()
        phoneSession = null
        route = null
        lastResult = null
        preview?.release()
        preview = null
        pictures?.retire()
        pictures = null
        raws?.retire()
        raws = null
        scans?.close()
        scans = null
        recorder?.release()
        recorder = null
    }

    @SuppressLint("MissingPermission") // The viewfinder is only composed once the permission is held.
    private fun open() {
        val lens = lens ?: return
        val mine = ++generation
        try {
            manager.openCamera(lens.openId, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (mine != generation) return camera.close()
                    device = camera
                    guarded(::configure)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (mine == generation || device === camera) fail(CameraAccessException.CAMERA_IN_USE)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (mine != generation && device !== camera) return
                    fail(
                        when (error) {
                            ERROR_CAMERA_IN_USE, ERROR_MAX_CAMERAS_IN_USE -> CameraAccessException.CAMERA_IN_USE
                            ERROR_CAMERA_DISABLED -> CameraAccessException.CAMERA_DISABLED
                            else -> CameraAccessException.CAMERA_ERROR
                        },
                    )
                }
            })
        } catch (e: SecurityException) {
            Log.w(TAG, "No camera permission", e)
            fail(CameraAccessException.CAMERA_DISABLED)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No such camera", e)
            fail(CameraAccessException.CAMERA_ERROR)
        }
    }

    // --- Session ---------------------------------------------------------------------------------------------

    /** The size [format] is written in with this lens, or null if it is not. */
    private fun size(lens: Lens, format: Format): Size? = when (format) {
        Format.RAW_JPEG -> lens.jpegSize.takeIf { lens.rawSize != null }
        Format.RAW -> lens.rawSize
        Format.JPEG -> lens.jpegSize
        Format.HEIC -> lens.heicSize
        Format.HDR -> lens.hdrSize
        Format.FULL -> lens.fullJpegSize
        Format.FULL_RAW -> lens.fullRawSize
    }

    /**
     * Best first. Phones differ in what they can do at once, so each step gives up one thing: first the way the lens
     * is addressed, then what is written.
     *
     * The combined camera gets the phone's own many-frame processing, and at its natural zoom it is the main lens, so
     * the main lens goes that way. For any other lens it may answer with a crop of the main one, so those are
     * addressed by themselves.
     */
    private fun routes(lens: Lens): List<Route> {
        val ways = when {
            lens.physicalId == null || !setup.direct -> listOf(false)
            lens.main -> listOf(false, true)
            else -> listOf(true, false)
        }
        // Off the combined camera, RAW is always the main lens whatever the zoom: not what was asked for.
        fun own(direct: Boolean) = direct || lens.physicalId == null || lens.main || !setup.direct
        return when (setup.mode) {
            // Slow motion belongs to the camera as a whole.
            Mode.SLOW -> listOf(Route(false, film = true))
            Mode.LAPSE -> ways.map { Route(it, film = true) }
            Mode.SCAN -> ways.map { Route(it, scan = true) }
            Mode.VIDEO -> buildList {
                if (setup.film.codec == Codec.HDR && lens.hdrFilm) for (w in ways) add(Route(w, film = true, hdr = true))
                for (w in ways) add(Route(w, Format.JPEG, film = true))
                for (w in ways) add(Route(w, film = true))
            }
            Mode.PHOTO, Mode.NIGHT, Mode.MOSKVA -> if (setup.stack) {
                val raw = lens.rawSize != null && setup.format in RAWS
                val picture = lens.yuvSize != null && setup.format != Format.RAW
                buildList {
                    if (raw && picture) for (w in ways) if (own(w)) add(Route(w, yuv = true, raw = true))
                    if (raw && !picture) for (w in ways) if (own(w)) add(Route(w, raw = true))
                    if (lens.yuvSize != null) for (w in ways) add(Route(w, yuv = true))
                }
            } else {
                val wanted = listOf(setup.format) + when (setup.format) {
                    Format.RAW -> listOf(Format.RAW_JPEG, Format.JPEG)
                    Format.FULL_RAW -> listOf(Format.RAW, Format.JPEG)
                    else -> listOf(Format.JPEG)
                }
                wanted.distinct().filter { size(lens, it) != null }.flatMap { f ->
                    val full = f == Format.FULL || f == Format.FULL_RAW
                    ways.filter { own(it) || f !in RAWS && !full }.map { Route(it, f, raw = f in RAWS, full = full) }
                }
            }
        }
    }

    private fun configure() {
        val lens = lens ?: return
        generation++
        watchers.clear()
        closeSession()
        if (setup.mode == Mode.NIGHT && setup.extension != null) return configurePhone(lens, setup.extension!!, generation)
        attempt(lens, routes(lens), generation)
    }

    private fun attempt(lens: Lens, routes: List<Route>, mine: Int) {
        val camera = device ?: return
        val texture = texture ?: return
        val route = routes.firstOrNull() ?: run {
            shut()
            _status.value = Status.Failed(if (setup.mode.films) Status.Reason.UNSUPPORTED else Status.Reason.BROKEN)
            return
        }
        closeSession()

        fun giveUp(why: String) {
            Log.i(TAG, "Lens ${lens.key} $route: $why")
            attempt(lens, routes.drop(1), mine)
        }

        val slow = setup.mode == Mode.SLOW
        val film = setup.film
        val shown = when {
            slow -> Size(film.size.width, film.size.height)
            setup.mode.films -> lens.filmPreviewSize
            else -> lens.previewSize
        }
        texture.setDefaultBufferSize(shown.width, shown.height)
        val previewSurface = Surface(texture).also { preview = it }
        val filmSurface = if (!route.film) null else try {
            val fps = when (setup.mode) { Mode.SLOW -> film.slowFps; Mode.LAPSE -> 30; else -> film.fps }
            val codec = if (route.hdr) Codec.HDR else if (film.codec == Codec.AVC) Codec.AVC else Codec.HEVC
            FilmRecorder(Size(film.size.width, film.size.height), fps, codec, film.bitRate(film.size, fps), microphone).also { recorder = it }.surface
        } catch (e: Exception) {
            return giveUp("encoder: $e")
        }
        val pictureFormat = when (route.format) {
            Format.RAW, Format.FULL_RAW, null -> if (route.yuv) ImageFormat.YUV_420_888 else null
            Format.HEIC -> ImageFormat.HEIC
            Format.HDR -> ImageFormat.JPEG_R
            else -> ImageFormat.JPEG
        }
        val pictureSize = if (route.yuv) lens.yuvSize else if (route.format == Format.RAW_JPEG) lens.jpegSize else route.format?.let { size(lens, it) }
        if (pictureFormat != null && pictureSize != null) pictures = Tray(ImageReader.newInstance(pictureSize.width, pictureSize.height, pictureFormat, 4), ::onPicture)
        if (route.raw || route.format == Format.FULL_RAW) (if (route.full) lens.fullRawSize else lens.rawSize)?.let {
            raws = Tray(ImageReader.newInstance(it.width, it.height, ImageFormat.RAW_SENSOR, if (route.full) 2 else 5), ::onRaw)
        }
        if (route.scan) lens.scanSize?.let { scans = ImageReader.newInstance(it.width, it.height, ImageFormat.YUV_420_888, 2).also(::scan) }

        val outputs = listOfNotNull(
            OutputConfiguration(previewSurface).apply {
                if (route.hdr && !lens.hdrFilmPlainPreview) dynamicRangeProfile = DynamicRangeProfiles.HLG10
            },
            filmSurface?.let {
                OutputConfiguration(it).apply {
                    // Sound is stamped on the same clock.
                    timestampBase = OutputConfiguration.TIMESTAMP_BASE_MONOTONIC
                    if (route.hdr) dynamicRangeProfile = DynamicRangeProfiles.HLG10
                }
            },
            pictures?.let { OutputConfiguration(it.surface) }?.apply { if (route.full) addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION) },
            raws?.let { OutputConfiguration(it.surface) }?.apply { if (route.full) addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION) },
            scans?.let { OutputConfiguration(it.surface) },
        )
        if (route.direct) outputs.forEach { it.setPhysicalCameraId(lens.physicalId) }

        val kind = if (slow) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR
        val config = SessionConfiguration(kind, outputs, executor, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (mine != generation) return s.close()
                session = s
                this@CameraEngine.route = route
                settleExposure()
                post(::repeat)
                val written = if (setup.stack) (if (route.raw && route.yuv) Format.RAW_JPEG else if (route.raw) Format.RAW else Format.JPEG) else route.format ?: Format.JPEG
                _status.value = Status.Live(lens, route.direct || lens.physicalId == null || lens.main, written, setup.film.takeIf { route.film }, route.hdr)
            }

            override fun onReady(s: CameraCaptureSession) { if (s === session) ranOut() }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                if (mine == generation) guarded { giveUp("refused") }
            }
        })
        val supported = slow || try {
            camera.isSessionConfigurationSupported(config)
        } catch (_: UnsupportedOperationException) {
            true // It cannot say; asking for it will.
        } catch (_: IllegalArgumentException) {
            false
        }
        if (!supported) return giveUp("not supported")
        try {
            camera.createCaptureSession(config)
        } catch (e: IllegalArgumentException) {
            giveUp(e.message ?: "invalid")
        } catch (e: UnsupportedOperationException) {
            giveUp(e.message ?: "unsupported")
        }
    }

    private fun scan(reader: ImageReader) = reader.setOnImageAvailableListener({ r ->
        val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
        image.use {
            val plane = it.planes[0]
            val out = ByteArray(it.width * it.height)
            val from = plane.buffer
            for (y in 0 until it.height) {
                from.position(y * plane.rowStride)
                from.get(out, y * it.width, it.width)
            }
            onScan?.invoke(out, it.width, it.height)
        }
    }, handler)

    /**
     * After a long exposure more frames of [each] milliseconds are under way than were wanted. Cancelling them can take the
     * camera down, and changing the session under them makes Android give up on it after five seconds. So they are let
     * run out, and everything else waits.
     */
    private fun runOut(each: Long) {
        runningOut = true
        val mine = ++outs
        handler.postDelayed({ if (mine == outs) guarded(::ranOut) }, (each * PIPELINE + SETTLE_MS) * patience)
    }

    private fun ranOut() {
        if (!runningOut || stacking) return
        runningOut = false
        longest = 0
        post { if (next != null && idle()) runNext() else repeat() }
    }

    private fun idle() = expected.isEmpty() && coming.isEmpty() && submitted == 0 && !runningOut

    // --- Preview ---------------------------------------------------------------------------------------------

    /** What the sensor can be set to in this mode: while filming, no longer than a frame. */
    private fun limits(): Metering.Limits? {
        val l = lens?.limits ?: return null
        return if (setup.mode == Mode.VIDEO) l.copy(maxTimeNs = minOf(l.maxTimeNs, Stops.SECOND / setup.film.fps)) else l
    }

    private fun caps(): Metering.Caps = if (setup.mode == Mode.VIDEO && manner.caps.slowestNs == null) manner.caps.copy(slowestNs = Stops.SECOND / setup.film.fps) else manner.caps

    /** Whether exposure is this app's to set. High speed and the phone's own modes allow no hand in it. */
    private fun ownExposure() = limits() != null && setup.mode != Mode.SLOW && phoneSession == null && setup.mode != Mode.NIGHT &&
        (!controls.autoExposure || !manner.caps.none || manner.pattern == Pattern.HIGHLIGHT)

    /** Works out shutter and ISO when they are ours to set, starting from what the phone last chose. */
    private fun settleExposure() {
        val limits = limits()
        if (limits == null || !ownExposure()) {
            manual = null
            _telemetry.value = _telemetry.value.copy(gainStops = 0.0)
            return
        }
        val from = manual ?: lastAuto ?: Metering.Exposure(16_666_667, 200)
        manual = Metering.Exposure(
            (controls.shutterNs ?: from.timeNs).coerceIn(limits.minTimeNs, limits.maxTimeNs),
            (controls.iso ?: from.iso).coerceIn(limits.minIso, limits.maxIso),
        )
    }

    private fun repeat() {
        phoneSession?.let { return it.repeatPreview() }
        val s = session ?: return
        if (flashing || stacking || runningOut) return
        val film = filming && setup.mode != Mode.LAPSE
        val request = previewRequest(film).build()
        if (s is CameraConstrainedHighSpeedCaptureSession) s.setRepeatingBurst(s.createHighSpeedRequestList(request), results, handler)
        else s.setRepeatingRequest(request, results, handler)
    }

    private fun previewRequest(film: Boolean = false): CaptureRequest.Builder {
        val builder = device!!.createCaptureRequest(if (setup.mode.films) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
        builder.addTarget(preview!!)
        if (film) recorder?.let { builder.addTarget(it.surface) }
        scans?.let { builder.addTarget(it.surface) }
        val limits = lens?.limits
        val exposure = manual?.let { if (limits != null && setup.mode != Mode.VIDEO) Metering.preview(it, limits).exposure else it }
        apply(builder, exposure, final = film)
        val rate = when (setup.mode) {
            Mode.VIDEO -> lens?.steadyRate(setup.film.fps)
            Mode.SLOW -> slowRate(film)
            else -> lens?.previewRate
        }
        if (rate != null && manual == null) builder[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = rate
        return builder
    }

    private fun slowRate(film: Boolean): Range<Int>? {
        val fps = setup.film.slowFps
        if (film) return Range(fps, fps)
        val map = lens?.let { manager.getCameraCharacteristics(it.openId)[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] } ?: return Range(fps, fps)
        // Only the preview is drawn now, and it needs no more than it can show.
        return map.getHighSpeedVideoFpsRangesFor(Size(setup.film.size.width, setup.film.size.height)).filter { it.upper == fps }.minByOrNull { it.lower } ?: Range(fps, fps)
    }

    /** The colour to photograph with: by hand if set, else the phone's own, held still where that is needed. */
    private fun balance(lens: Lens): WhiteBalance.Setting? = controls.kelvin?.let { k -> lens.colour?.let { WhiteBalance.solve(k, controls.tint, it) } }

    /** What preview, film and picture have in common. [final] requests are kept, and carry everything the look asks for. */
    private fun apply(b: CaptureRequest.Builder, exposure: Metering.Exposure?, final: Boolean) {
        val lens = lens ?: return
        val c = controls
        b[CaptureRequest.CONTROL_MODE] = CameraMetadata.CONTROL_MODE_AUTO
        b[CaptureRequest.CONTROL_ZOOM_RATIO] = zoomRatio(lens)

        if (exposure != null) {
            b[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_OFF
            b[CaptureRequest.SENSOR_EXPOSURE_TIME] = exposure.timeNs
            b[CaptureRequest.SENSOR_SENSITIVITY] = exposure.iso
            b[CaptureRequest.SENSOR_FRAME_DURATION] = maxOf(exposure.timeNs, if (setup.mode == Mode.VIDEO) Stops.SECOND / setup.film.fps else FRAME_NS)
            if (lens.chars[CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE] != null) b[CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST] = 100
        } else {
            b[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_ON
            b[CaptureRequest.CONTROL_AE_LOCK] = c.exposureLocked
            if (lens.evStep > 0) {
                b[CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION] = (c.ev / lens.evStep).roundToInt().coerceIn(lens.evSteps.first, lens.evSteps.last)
            }
            b[CaptureRequest.CONTROL_AE_ANTIBANDING_MODE] = when (manner.flicker) {
                Flicker.AUTO -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO
                Flicker.HZ50 -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ
                Flicker.HZ60 -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ
                Flicker.OFF -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_OFF
            }
        }
        b[CaptureRequest.FLASH_MODE] = if (c.flash == Flash.TORCH && lens.hasFlash) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF

        val byHand = balance(lens)
        val colour = if (measuring) 1.0 else manner.look.colour
        // More or less colour is part of the matrix, which automatic white balance keeps to itself. So the kept
        // picture holds the balance the phone last found, and the preview is coloured by the shader meanwhile.
        val held = if (byHand == null && final && colour != 1.0) heldColour ?: lastColour else null
        val balance = byHand ?: held
        if (balance != null) {
            b[CaptureRequest.CONTROL_AWB_MODE] = CameraMetadata.CONTROL_AWB_MODE_OFF
            b[CaptureRequest.COLOR_CORRECTION_MODE] = CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            val (r, g, bl) = balance.gains.map { it.toFloat() }
            b[CaptureRequest.COLOR_CORRECTION_GAINS] = RggbChannelVector(r, g, g, bl)
            val m = if (colour == 1.0) balance.transform else saturation(colour) * balance.transform
            b[CaptureRequest.COLOR_CORRECTION_TRANSFORM] = ColorSpaceTransform(m.m.map { Rational((it * 10_000).roundToInt(), 10_000) }.toTypedArray())
        } else {
            b[CaptureRequest.CONTROL_AWB_MODE] = CameraMetadata.CONTROL_AWB_MODE_AUTO
            b[CaptureRequest.CONTROL_AWB_LOCK] = c.whiteLocked
        }

        if (manner.look.ownCurve && lens.canCurve && route?.hdr != true) {
            b[CaptureRequest.TONEMAP_MODE] = CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE
            b[CaptureRequest.TONEMAP_CURVE] = curve(lens)
        }
        level(b, CaptureRequest.NOISE_REDUCTION_MODE, lens.noiseModes, manner.look.noise, final, listOf(CameraMetadata.NOISE_REDUCTION_MODE_OFF, CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL), CameraMetadata.NOISE_REDUCTION_MODE_FAST, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        level(b, CaptureRequest.EDGE_MODE, lens.edgeModes, manner.look.sharpening, final, listOf(CameraMetadata.EDGE_MODE_OFF), CameraMetadata.EDGE_MODE_FAST, CameraMetadata.EDGE_MODE_HIGH_QUALITY)

        focus(b, lens)
        if (lens.faces > 0) b[CaptureRequest.STATISTICS_FACE_DETECT_MODE] = if (manner.faces && !setup.mode.films) CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE else CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF

        val film = setup.mode == Mode.VIDEO
        val steady = setup.film.steady
        if (film) b[CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE] =
            if (steady == Steady.FULL && CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON in lens.steadyModes) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        if (lens.hasOis) {
            val on = if (film) steady != Steady.OFF else manner.stabilise
            b[CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE] = if (on) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF
        }
    }

    private fun zoomRatio(lens: Lens): Float {
        val base = if (route?.direct == true || lens.physicalId == null) lens.crop else lens.hostZoom
        return (base * controls.zoom).coerceIn(lens.minZoom, lens.maxZoom)
    }

    private fun level(b: CaptureRequest.Builder, key: CaptureRequest.Key<Int>, offered: IntArray, wanted: Level, final: Boolean, off: List<Int>, low: Int, high: Int) {
        val mode = when (wanted) {
            Level.OFF -> off.firstOrNull(offered::has)
            Level.LOW -> low
            // Its best work takes time, which only a still picture has.
            Level.HIGH -> if (final && !setup.mode.films) high else low
        }
        if (mode != null && offered.has(mode)) b[key] = mode
    }

    private var curveFor: Look? = null
    private var curve: TonemapCurve? = null

    private fun curve(lens: Lens): TonemapCurve {
        val look = manner.look
        curve?.let { if (curveFor == look) return it }
        val points = Curves.build(look.curve, look.contrast / 5.0, look.shadows / 5.0, lens.tonePoints)
        return TonemapCurve(points, points, points).also { curve = it; curveFor = look }
    }

    private fun single() = manner.focusing == AutoFocus.SINGLE || controls.focusLocked

    private fun focus(b: CaptureRequest.Builder, lens: Lens) {
        val c = controls
        val following = if (setup.mode.films) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        when {
            c.focus != null && lens.closestFocus > 0 -> {
                b[CaptureRequest.CONTROL_AF_MODE] = CameraMetadata.CONTROL_AF_MODE_OFF
                b[CaptureRequest.LENS_FOCUS_DISTANCE] = c.focus.coerceIn(0f, lens.closestFocus)
            }
            single() && lens.afModes.has(CameraMetadata.CONTROL_AF_MODE_AUTO) -> b[CaptureRequest.CONTROL_AF_MODE] = CameraMetadata.CONTROL_AF_MODE_AUTO
            lens.afModes.has(following) -> b[CaptureRequest.CONTROL_AF_MODE] = following
            else -> b[CaptureRequest.CONTROL_AF_MODE] = CameraMetadata.CONTROL_AF_MODE_OFF
        }
        val f = face?.takeIf { manner.faces }
        if (lens.afRegions > 0) {
            val p = c.point
            if (p != null) b[CaptureRequest.CONTROL_AF_REGIONS] = arrayOf(region(lens, p.x, p.y, 0.1f))
            else if (f != null) b[CaptureRequest.CONTROL_AF_REGIONS] = arrayOf(region(lens, (f.left + f.right) / 2, (f.top + f.bottom) / 2, 0.12f))
        }
        if (lens.aeRegions > 0) {
            val p = c.meteredAt
            when {
                manner.pattern == Pattern.SPOT -> b[CaptureRequest.CONTROL_AE_REGIONS] = arrayOf(region(lens, p?.x ?: 0.5f, p?.y ?: 0.5f, 0.05f))
                manner.pattern == Pattern.CENTRE -> b[CaptureRequest.CONTROL_AE_REGIONS] = arrayOf(region(lens, p?.x ?: 0.5f, p?.y ?: 0.5f, 0.4f))
                p != null -> b[CaptureRequest.CONTROL_AE_REGIONS] = arrayOf(region(lens, p.x, p.y, 0.12f))
                f != null -> b[CaptureRequest.CONTROL_AE_REGIONS] = arrayOf(region(lens, (f.left + f.right) / 2, (f.top + f.bottom) / 2, 0.2f))
            }
        }
    }

    private fun region(lens: Lens, x: Float, y: Float, share: Float): MeteringRectangle {
        val (sx, sy) = Attitude.toSensor(x, y, lens.sensorOrientation, lens.front)
        val a: Rect = lens.activeArray
        val w = (a.width() * share).toInt()
        val h = (a.height() * share).toInt()
        val left = (a.left + sx * a.width() - w / 2f).toInt().coerceIn(a.left, a.right - w)
        val top = (a.top + sy * a.height() - h / 2f).toInt().coerceIn(a.top, a.bottom - h)
        return MeteringRectangle(left, top, w, h, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    private fun focusOnce() {
        val s = session ?: return
        if (s is CameraConstrainedHighSpeedCaptureSession || !single()) return
        if (lens?.afModes?.contains(CameraMetadata.CONTROL_AF_MODE_AUTO) != true) return
        s.capture(previewRequest(filming && setup.mode == Mode.VIDEO).apply { this[CaptureRequest.CONTROL_AF_TRIGGER] = CameraMetadata.CONTROL_AF_TRIGGER_CANCEL }.build(), null, handler)
        s.capture(previewRequest(filming && setup.mode == Mode.VIDEO).apply { this[CaptureRequest.CONTROL_AF_TRIGGER] = CameraMetadata.CONTROL_AF_TRIGGER_START }.build(), results, handler)
    }

    private val results = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, total: TotalCaptureResult) {
            if (s !== session) return
            lastResult = total
            val it = watchers.iterator()
            while (it.hasNext()) if (it.next()(total)) it.remove()

            val lens = lens ?: return
            val seen = physical(total)
            val measured = exposureOf(seen)
            if (manual == null) lastAuto = measured
            if (controls.kelvin == null && !filming && !stacking) lastColour = colourOf(seen)
            // Figures nobody can read thirty times a second are not shown thirty times a second.
            val now = SystemClock.uptimeMillis()
            if (now - lastShownAt < READOUT_MS) return
            lastShownAt = now
            val faces = if (manner.faces) facesOf(lens, seen) else emptyList()
            follow(faces.maxByOrNull { (it.right - it.left) * (it.bottom - it.top) })
            val shown = manual ?: measured
            _telemetry.value = _telemetry.value.copy(
                shutterNs = shown?.timeNs,
                iso = shown?.iso,
                focus = controls.focus ?: seen[CaptureResult.LENS_FOCUS_DISTANCE],
                kelvin = controls.kelvin ?: autoKelvin(lens, seen),
                focused = when (total[CaptureResult.CONTROL_AF_STATE]) {
                    CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED, CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED -> true
                    CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> false
                    else -> null
                },
                faces = faces,
            )
        }
    }

    private fun follow(f: Face?) {
        val before = face
        val moved = (f == null) != (before == null) || (f != null && before != null && abs(f.left - before.left) + abs(f.top - before.top) > 0.06f)
        if (!moved) return
        face = f
        repeat()
    }

    private fun facesOf(lens: Lens, r: CaptureResult): List<Face> {
        val a = lens.activeArray
        if (a.isEmpty) return emptyList()
        return r[CaptureResult.STATISTICS_FACES].orEmpty().filter { it.score >= 40 }.map {
            fun at(x: Int, y: Int) = Attitude.toPreview((x - a.left).toFloat() / a.width(), (y - a.top).toFloat() / a.height(), lens.sensorOrientation, lens.front)
            val (x1, y1) = at(it.bounds.left, it.bounds.top)
            val (x2, y2) = at(it.bounds.right, it.bounds.bottom)
            Face(minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2))
        }
    }

    /** The result of the lens actually in use, which knows its own exposure and focus. */
    private fun physical(total: TotalCaptureResult): CaptureResult =
        lens?.physicalId?.takeIf { route?.direct == true }?.let { total.physicalCameraTotalResults[it] } ?: total

    private fun exposureOf(r: CaptureResult): Metering.Exposure? {
        val time = r[CaptureResult.SENSOR_EXPOSURE_TIME] ?: return null
        val iso = r[CaptureResult.SENSOR_SENSITIVITY] ?: return null
        val boost = r[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST] ?: 100
        return Metering.Exposure(time, (iso * boost / 100.0).roundToInt())
    }

    private fun colourOf(r: CaptureResult): WhiteBalance.Setting? {
        val g = r[CaptureResult.COLOR_CORRECTION_GAINS] ?: return null
        val t = r[CaptureResult.COLOR_CORRECTION_TRANSFORM] ?: return null
        return WhiteBalance.Setting(
            doubleArrayOf(g.red.toDouble(), (g.greenEven + g.greenOdd) / 2.0, g.blue.toDouble()),
            Mat3(DoubleArray(9) { t.getElement(it % 3, it / 3).toDouble() }),
        )
    }

    private fun autoKelvin(lens: Lens, r: CaptureResult): Int? {
        val gains = r[CaptureResult.COLOR_CORRECTION_GAINS] ?: return null
        return lens.kelvins?.read(gains.red.toDouble(), gains.blue.toDouble())
    }

    /**
     * Turns a grey card at a point into a white balance, and calls [apply] with each better guess. The preview's
     * tones are not quite the sensor's, so it looks again after each correction until grey is grey.
     */
    suspend fun measureGrey(at: Point, apply: (Int, Int) -> Unit): Boolean = withContext(dispatcher) {
        val colours = lens?.colour ?: return@withContext false
        measuring = true
        try {
            var found = false
            for (round in 0 until 4) {
                val seen = lastReading?.colourAt(at.x, at.y) ?: return@withContext found
                val neutral = seen.max() / seen.min().coerceAtLeast(1e-4) < 1.02
                if (found && neutral) break
                val current = lens?.let(::balance) ?: lastColour ?: return@withContext false
                val (kelvin, tint) = GreyCard.solve(seen, current, colours) ?: return@withContext found
                apply(kelvin, tint)
                found = true
                delay(GREY_WAIT_MS)
            }
            found
        } finally {
            measuring = false
            post(::repeat)
        }
    }

    // --- Pictures --------------------------------------------------------------------------------------------

    /** An image reader that never hands out more than it has, and closes only when everything is given back. */
    private inner class Tray(private val reader: ImageReader, private val onImage: (Image, () -> Unit) -> Unit) {
        val surface: Surface get() = reader.surface
        private var out = 0
        private var retired = false

        init { takeBack() }

        fun takeBack() {
            reader.setOnImageAvailableListener({ drain() }, handler)
            // Nothing announces what is in the queue already, and a full queue holds up the whole camera.
            handler.post { drain() }
        }

        /** Every image goes to [use] on another thread for a while, and is given back as soon as it returns. */
        fun lend(to: Handler, use: (Image) -> Unit) = reader.setOnImageAvailableListener({ r ->
            try {
                r.acquireNextImage()?.use(use)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "A frame was lost", e)
            }
        }, to)

        private fun drain() {
            while (!retired && out < reader.maxImages - 1) {
                val image = reader.acquireNextImage() ?: return
                out++
                onImage(image) {
                    handler.post {
                        image.close()
                        out--
                        if (retired && out == 0) reader.close() else drain()
                    }
                }
            }
        }

        fun retire() {
            retired = true
            if (out == 0) reader.close()
        }
    }

    private class RawImage(val image: Image, val release: () -> Unit)

    private class Early(val timestamp: Long, val still: (Expected) -> Boolean, val use: (Expected?) -> Unit)

    /** A picture on its way: what the camera still has to deliver for it. */
    private class Expected(val index: Int, val wantsPicture: Boolean, val wantsRaw: Boolean) {
        val result = CompletableDeferred<TotalCaptureResult?>()
        val picture = CompletableDeferred<ByteArray>()
        val raw = CompletableDeferred<RawImage>()
        private val asked = SystemClock.uptimeMillis()

        fun arrived(what: String) = Log.d(TAG, "$what of ${index + 1} after ${SystemClock.uptimeMillis() - asked} ms")

        fun fail(e: Exception) {
            result.completeExceptionally(e)
            picture.completeExceptionally(e)
            raw.completeExceptionally(e)
        }
    }

    /**
     * Finds the exposure an image belongs to, by its time. Images and the news that their exposure began travel
     * separately, and an image can win: it then waits here until its exposure is known. Processing that forgets the
     * time delivers in order. [use] gets null for an image nobody asked for.
     */
    private fun match(timestamp: Long, still: (Expected) -> Boolean, use: (Expected?) -> Unit) {
        val known = expected[timestamp]?.takeIf(still)
        when {
            known != null -> use(known)
            coming.isNotEmpty() -> early += Early(timestamp, still, use)
            else -> use(expected.values.firstOrNull(still))
        }
    }

    /** [e] began at [timestamp], or never will, and whatever came for it before is handed over. */
    private fun begun(e: Expected, timestamp: Long?) {
        if (!coming.remove(e)) return
        if (timestamp != null) expected[timestamp] = e
        val ready = early.filter { it.timestamp == timestamp || coming.isEmpty() }
        early.removeAll(ready)
        ready.forEach { match(it.timestamp, it.still, it.use) }
    }

    private fun onPicture(image: Image, release: () -> Unit) {
        val bytes = image.planes[0].buffer.let { b -> ByteArray(b.remaining()).also(b::get) }
        val timestamp = image.timestamp
        release()
        match(timestamp, { it.wantsPicture && !it.picture.isCompleted }) { e ->
            e?.arrived("Picture")
            e?.picture?.complete(bytes)
        }
    }

    private fun onRaw(image: Image, release: () -> Unit) = match(image.timestamp, { it.wantsRaw && !it.raw.isCompleted }) { e ->
        e?.arrived("RAW")
        if (e?.raw?.complete(RawImage(image, release)) != true) release()
    }

    /** Pictures exposed and still being finished by the phone. */
    class Exposed internal constructor(val count: Int, private val develop: suspend (Int) -> Shot) {
        /** Waits for the picture itself. Each must be asked for, so that its memory is given back. */
        suspend fun shot(i: Int): Shot = develop(i)
    }

    /**
     * Exposes one picture per frame, back to back, and returns when the shutter has closed on the last one. The
     * camera can then be used again while the pictures are fetched with [Exposed.shot]. [held] is how the phone is
     * held, in quarter turns clockwise. A [quick] picture skips the slow improvements.
     */
    suspend fun take(frames: List<Frame>, held: Int, quick: Boolean = false, onOpen: (Int) -> Unit = {}): Exposed = onCamera {
        phoneSession?.let { return@onCamera takeByPhone(it, held) }
        val s = session ?: throw CaptureException("The camera is not ready")
        val lens = lens ?: throw CaptureException("The camera is not ready")
        val route = route ?: throw CaptureException("The camera is not ready")
        val pictureTray = pictures
        val rawTray = raws
        if (pictureTray == null && rawTray == null) throw CaptureException("This mode takes no pictures")
        submitted++
        try {
            if (!quick) settleFocus()
            val metredFlash = manual == null && lens.hasFlash && !filming &&
                (controls.flash == Flash.ON || controls.flash == Flash.AUTO && lastResult?.get(CaptureResult.CONTROL_AE_STATE) == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED)
            if (metredFlash) preflash(s)

            val turn = Attitude.pictureRotation(lens.sensorOrientation, held, lens.front)
            val waiting = frames.mapIndexed { i, _ -> Expected(i, pictureTray != null, rawTray != null) }
            val requests = frames.map { f ->
                val template = if (filming) CameraDevice.TEMPLATE_VIDEO_SNAPSHOT else CameraDevice.TEMPLATE_STILL_CAPTURE
                s.device.createCaptureRequest(template).apply {
                    pictureTray?.let { addTarget(it.surface) }
                    rawTray?.let { addTarget(it.surface) }
                    if (filming) {
                        addTarget(preview!!)
                        recorder?.let { addTarget(it.surface) }
                    }
                    apply(this, f.exposure ?: manual, final = true)
                    if (f.focus != null) {
                        this[CaptureRequest.CONTROL_AF_MODE] = CameraMetadata.CONTROL_AF_MODE_OFF
                        this[CaptureRequest.LENS_FOCUS_DISTANCE] = f.focus
                    }
                    // A series keeps one colour throughout.
                    if (frames.size > 1 && controls.kelvin == null) this[CaptureRequest.CONTROL_AWB_LOCK] = true
                    finish(this, turn)
                    if (quick) {
                        if (lens.noiseModes.has(CameraMetadata.NOISE_REDUCTION_MODE_FAST) && manner.look.noise != Level.OFF) this[CaptureRequest.NOISE_REDUCTION_MODE] = CameraMetadata.NOISE_REDUCTION_MODE_FAST
                        if (lens.edgeModes.has(CameraMetadata.EDGE_MODE_FAST) && manner.look.sharpening != Level.OFF) this[CaptureRequest.EDGE_MODE] = CameraMetadata.EDGE_MODE_FAST
                    }
                    if (route.full) this[CaptureRequest.SENSOR_PIXEL_MODE] = CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
                    if (rawTray != null) this[CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE] = CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON
                    if (metredFlash) this[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                    else if (controls.flash == Flash.ON && lens.hasFlash && !filming) this[CaptureRequest.FLASH_MODE] = CameraMetadata.FLASH_MODE_SINGLE
                }.build()
            }
            val callback = object : CameraCaptureSession.CaptureCallback() {
                private fun of(r: CaptureRequest) = waiting[requests.indexOf(r).coerceAtLeast(0)]
                override fun onCaptureStarted(s: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                    val e = of(request)
                    begun(e, timestamp)
                    e.arrived("Exposure")
                    onOpen(e.index)
                }

                override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, total: TotalCaptureResult) {
                    of(request).arrived("Result")
                    of(request).result.complete(total)
                }

                override fun onCaptureFailed(s: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    of(request).fail(CaptureException("The camera did not take the picture (${failure.reason})"))
                    begun(of(request), null)
                }

                override fun onCaptureBufferLost(s: CameraCaptureSession, request: CaptureRequest, target: Surface, frameNumber: Long) {
                    val e = CaptureException("The picture was lost")
                    if (target == rawTray?.surface) of(request).raw.completeExceptionally(e) else if (target == pictureTray?.surface) of(request).picture.completeExceptionally(e)
                }
            }
            coming += waiting
            if (requests.size == 1) s.capture(requests[0], callback, handler) else s.captureBurst(requests, callback, handler)

            val exposing = frames.sumOf { (it.exposure ?: manual)?.timeNs ?: 0L } / 1_000_000
            try {
                withTimeout(exposing + CAPTURE_WAIT_MS * patience) { waiting.forEach { it.result.await() } }
            } catch (e: Exception) {
                waiting.forEach { begun(it, null) }
                expected.values.removeAll(waiting.toSet())
                waiting.forEach { w ->
                    runCatching { w.raw.getCompleted() }.getOrNull()?.release?.invoke()
                    w.fail(CaptureException("The series was given up"))
                }
                throw e
            }
            Exposed(frames.size) { i -> develop(waiting[i], lens, route, turn) }
        } finally {
            submitted--
            flashing = false
            post { if (next != null && idle()) runNext() else repeat() }
        }
    }

    /** What every kept picture is told, however it is made. */
    private fun finish(b: CaptureRequest.Builder, turn: Int) {
        b[CaptureRequest.JPEG_QUALITY] = manner.quality.toByte()
        b[CaptureRequest.JPEG_ORIENTATION] = turn
        place?.let { b[CaptureRequest.JPEG_GPS_LOCATION] = it }
    }

    private suspend fun develop(e: Expected, lens: Lens, route: Route, turn: Int): Shot = onCamera {
        try {
            val total = e.result.await()
            val picture = if (e.wantsPicture) try {
                withTimeout(CAPTURE_WAIT_MS * patience) { e.picture.await() }
            } catch (x: Exception) {
                // Whatever else was delivered must not hold the camera up.
                e.raw.cancel()
                runCatching { e.raw.getCompleted() }.getOrNull()?.release?.invoke()
                throw x
            } else null
            // With a finished picture in hand, a RAW that never comes is no reason to lose it.
            val raw = if (e.wantsRaw) withTimeoutOrNull(RAW_WAIT_MS * patience) { runCatching { e.raw.await() }.getOrNull() } else null
            if (e.wantsRaw && raw == null) {
                Log.w(TAG, "No RAW arrived")
                e.raw.cancel()
                if (picture == null) throw CaptureException("The camera delivered no picture")
            }
            val seen = total?.let(::physical)
            val chars = if (route.direct || lens.physicalId == null) lens.chars else manager.getCameraCharacteristics(lens.openId)
            Shot(
                e.index, picture, if (route.format == Format.HEIC) "image/heic" else "image/jpeg",
                writeRaw = if (raw != null && seen != null) { out -> dng(chars, seen, turn).use { it.writeImage(out, raw.image) } } else null,
                focus = seen?.get(CaptureResult.LENS_FOCUS_DISTANCE),
                release = { raw?.release?.invoke() },
            )
        } finally {
            expected.values.remove(e)
            if (next != null && idle()) post(::runNext)
        }
    }

    private fun dng(chars: CameraCharacteristics, seen: CaptureResult, turn: Int) = DngCreator(chars, seen).apply {
        setOrientation(exifTurn(turn))
        place?.let(::setLocation)
    }

    private suspend fun <T> onCamera(block: suspend () -> T): T = withContext(dispatcher) {
        try {
            block()
        } catch (e: CameraAccessException) {
            throw CaptureException("The camera stopped", e)
        } catch (e: TimeoutCancellationException) {
            throw CaptureException("The camera did not answer in time", e)
        } catch (e: IllegalArgumentException) {
            throw CaptureException("The camera refused that", e)
        } catch (e: IllegalStateException) {
            // CancellationException is one of these, and is not a failure to report.
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            throw CaptureException("The camera stopped", e)
        }
    }

    /** Focus caught mid-hunt is given a moment to settle, and single focus without a point is asked for now. */
    private suspend fun settleFocus() {
        if (controls.focus != null) return
        if (single()) {
            if (controls.point != null || lens?.afModes?.contains(CameraMetadata.CONTROL_AF_MODE_AUTO) != true) return
            focusOnce()
            await(FOCUS_WAIT_MS * patience) { it[CaptureResult.CONTROL_AF_STATE].let { a -> a == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED || a == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED } }
        } else if (lastResult?.get(CaptureResult.CONTROL_AF_STATE) == CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN) {
            await(FOCUS_WAIT_MS * patience) { it[CaptureResult.CONTROL_AF_STATE] != CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN }
        }
    }

    /** Waits for focus to settle and says where it did, in dioptres. */
    suspend fun focused(): Float? = onCamera {
        settleFocus()
        controls.focus ?: lastResult?.let(::physical)?.get(CaptureResult.LENS_FOCUS_DISTANCE)
    }

    /** Lets the flash fire its measuring light and the exposure settle on it. */
    private suspend fun preflash(s: CameraCaptureSession) {
        flashing = true
        fun request(trigger: Int) = previewRequest().apply {
            this[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            this[CaptureRequest.CONTROL_AE_LOCK] = false
            this[CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER] = trigger
        }.build()
        s.setRepeatingRequest(request(CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE), results, handler)
        s.capture(request(CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START), results, handler)
        await(600) { it[CaptureResult.CONTROL_AE_STATE] == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE }
        await(3000) { it[CaptureResult.CONTROL_AE_STATE] != CameraMetadata.CONTROL_AE_STATE_PRECAPTURE }
    }

    /** Waits for a preview result that satisfies [test], or goes on without after [ms]. */
    private suspend fun await(ms: Long, test: (TotalCaptureResult) -> Boolean) {
        val met = CompletableDeferred<Unit>()
        val watcher: (TotalCaptureResult) -> Boolean = { r -> test(r).also { if (it) met.complete(Unit) } }
        watchers.add(watcher)
        withTimeoutOrNull(ms) { met.await() }
        watchers.remove(watcher)
    }

    /** The exposure a bracket is built around, and what the sensor allows. Null if this lens takes none by hand. */
    suspend fun exposure(): Pair<Metering.Exposure, Metering.Limits>? = withContext(dispatcher) {
        val l = lens?.limits ?: return@withContext null
        (manual ?: lastAuto)?.let { it to l }
    }

    // --- A long exposure from many frames --------------------------------------------------------------------

    /**
     * Gathers frames for [StackPlan.totalMs] and makes one picture of them, as a camera on a tripod with a dark
     * filter would. Ends early, keeping what it has, once [stopped] says so.
     */
    suspend fun stack(plan: StackPlan, held: Int, stopped: () -> Boolean, onFrame: (Int) -> Unit): Shot = onCamera {
        val s = session ?: throw CaptureException("The camera is not ready")
        val lens = lens ?: throw CaptureException("The camera is not ready")
        val route = route ?: throw CaptureException("The camera is not ready")
        val worker = HandlerThread("stack").apply { start() }
        val workHandler = Handler(worker.looper)
        submitted++
        stacking = true
        try {
            if (plan.focus == null) settleFocus()
            val exposure = plan.exposure ?: manual
            longest = exposure?.timeNs ?: 0
            val y = lens.yuvSize?.takeIf { route.yuv }?.let { Stack(it.width, it.height, false, plan.blend) }
            val u = y?.let { Stack(it.width / 2, it.height / 2, false, plan.blend) }
            val v = y?.let { Stack(it.width / 2, it.height / 2, false, plan.blend) }
            val raw = lens.rawSize?.takeIf { route.raw }?.let { Stack(it.width, it.height, true, plan.blend) }
            var open = true
            val failure = CompletableDeferred<Unit>()
            // A lens on its way to where it was sent spoils the first frames.
            val spoilt = if (plan.focus == null) 0 else 2
            var arrived = 0
            // Frames of a gathering before this one may still be coming in. They are told by their time.
            val from = java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE)
            fun gather(tray: Tray?, add: (Image) -> Unit) = tray?.lend(workHandler) { image -> if (open && image.timestamp >= from.get() && arrived++ >= spoilt && arrived - spoilt <= plan.most) try { add(image) } catch (e: OutOfMemoryError) { open = false; failure.completeExceptionally(e) } }
            gather(pictures) { i ->
                val (light, blue, red) = i.planes
                y!!.add(light.buffer, light.rowStride, light.pixelStride)
                u!!.add(blue.buffer, blue.rowStride, blue.pixelStride, light.buffer, light.rowStride)
                v!!.add(red.buffer, red.rowStride, red.pixelStride, light.buffer, light.rowStride)
                onFrame(y.frames)
            }
            gather(raws) { i ->
                raw!!.add(i.planes[0].buffer, i.planes[0].rowStride, i.planes[0].pixelStride)
                if (y == null) onFrame(raw.frames)
            }
            val turn = Attitude.pictureRotation(lens.sensorOrientation, held, lens.front)
            val request = s.device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(preview!!)
                pictures?.let { addTarget(it.surface) }
                raws?.let { addTarget(it.surface) }
                apply(this, exposure, final = true)
                if (exposure == null) this[CaptureRequest.CONTROL_AE_LOCK] = true
                plan.focus?.let {
                    this[CaptureRequest.CONTROL_AF_MODE] = CameraMetadata.CONTROL_AF_MODE_OFF
                    this[CaptureRequest.LENS_FOCUS_DISTANCE] = it.coerceIn(0f, lens.closestFocus)
                }
                if (controls.kelvin == null) this[CaptureRequest.CONTROL_AWB_LOCK] = true
                if (raw != null) this[CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE] = CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON
            }.build()
            var last: TotalCaptureResult? = null
            s.setRepeatingRequest(request, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) { from.compareAndSet(Long.MAX_VALUE, timestamp) }
                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, total: TotalCaptureResult) { last = total }
            }, handler)

            val each = exposure?.timeNs?.div(1_000_000) ?: 34
            val began = SystemClock.uptimeMillis()
            val enough = maxOf(plan.totalMs, each)
            while (SystemClock.uptimeMillis() - began < enough && !stopped() && !failure.isCompleted) delay(50)
            // At least one frame of each kind, however long it takes.
            withTimeoutOrNull(each * 2 + RAW_WAIT_MS * patience) { while (y?.frames == 0 || raw?.frames == 0) delay(30) }
            s.stopRepeating()
            runOut(each)
            val done = CompletableDeferred<Unit>()
            workHandler.post { open = false; done.complete(Unit) }
            done.await()
            pictures?.takeBack()
            raws?.takeBack()

            val count = y?.frames ?: raw?.frames ?: 0
            val total = last
            if (count == 0 || total == null) throw CaptureException("The camera delivered no frames")
            val seen = physical(total)
            val one = exposureOf(seen)
            val chars = if (route.direct || lens.physicalId == null) lens.chars else manager.getCameraCharacteristics(lens.openId)
            val quality = manner.quality
            val picture = if (y != null) withContext(kotlinx.coroutines.Dispatchers.Default) { jpeg(y, u!!, v!!, quality) } else null
            Shot(
                0, picture, "image/jpeg", focus = seen[CaptureResult.LENS_FOCUS_DISTANCE],
                writeRaw = raw?.takeIf { it.frames > 0 }?.let { r -> { out -> dng(chars, seen, turn).use { it.writeByteBuffer(out, Size(r.width, r.height), r.wide(), 0) } } },
                turn = turn,
                about = About((one?.timeNs ?: 0) * if (plan.blend == Blend.AVERAGE) count else 1, one?.iso, lens.aperture, lens.chars[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull(), lens.mm),
            )
        } catch (e: OutOfMemoryError) {
            throw CaptureException("There was not enough memory for this lens", e)
        } finally {
            stacking = false
            submitted--
            worker.quitSafely()
            pictures?.takeBack()
            raws?.takeBack()
            post { if (next != null && idle()) runNext() else repeat() }
        }
    }

    private fun jpeg(y: Stack, u: Stack, v: Stack, quality: Int): ByteArray {
        val nv21 = ByteArray(y.width * y.height * 3 / 2)
        y.into(nv21, 0, 1)
        v.into(nv21, y.width * y.height, 2)
        u.into(nv21, y.width * y.height + 1, 2)
        return ByteArrayOutputStream(nv21.size / 3).also {
            YuvImage(nv21, ImageFormat.NV21, y.width, y.height, null).compressToJpeg(Rect(0, 0, y.width, y.height), quality, it)
        }.toByteArray()
    }

    // --- Film ------------------------------------------------------------------------------------------------

    /** Starts filming on the camera's next frame. */
    suspend fun film(reel: Reel, held: Int) = onCamera {
        val r = recorder ?: throw CaptureException("The camera is not ready to film")
        val lens = lens ?: throw CaptureException("The camera is not ready to film")
        val pace = when (setup.mode) {
            Mode.SLOW -> Pace.Slowed(setup.film.slowFps / 30)
            Mode.LAPSE -> Pace.Even(30)
            else -> Pace.Real
        }
        heldColour = lastColour
        r.begin(reel, Attitude.pictureRotation(lens.sensorOrientation, held, lens.front), place, pace, setup.film.sound, setup.film.rawMic)
        filming = true
        repeat()
    }

    /** One frame of a time lapse, exposed as a photo is. */
    suspend fun lapseFrame() = onCamera {
        val s = session ?: throw CaptureException("The camera is not ready")
        val r = recorder ?: throw CaptureException("The camera is not ready")
        val done = CompletableDeferred<Unit>()
        submitted++
        try {
            val request = s.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(r.surface)
                apply(this, manual, final = true)
            }.build()
            s.capture(request, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, q: CaptureRequest, total: TotalCaptureResult) { done.complete(Unit) }
                override fun onCaptureFailed(s: CameraCaptureSession, q: CaptureRequest, f: CaptureFailure) { done.complete(Unit) }
            }, handler)
            withTimeoutOrNull((manual?.timeNs ?: 0) / 1_000_000 + CAPTURE_WAIT_MS * patience) { done.await() }
        } finally {
            submitted--
        }
    }

    /** Stops filming and closes the file. Returns whether anything was filmed. */
    suspend fun cut(): Boolean {
        recorder?.stopHere()
        val r = withContext(dispatcher) {
            filming = false
            heldColour = null
            guarded(::repeat)
            recorder
        } ?: return false
        return withContext(kotlinx.coroutines.Dispatchers.IO) { r.end() }
    }

    // --- The phone's own processing --------------------------------------------------------------------------

    /** The modes of its own the phone offers apps with this lens, such as Night. */
    fun phoneModes(lens: Lens): List<Int> = runCatching { manager.getCameraExtensionCharacteristics(lens.openId).supportedExtensions }.getOrDefault(emptyList())

    private fun configurePhone(lens: Lens, extension: Int, mine: Int) {
        val camera = device ?: return
        val texture = texture ?: return
        fun refuse(why: String) {
            Log.i(TAG, "Extension $extension: $why")
            shut()
            _status.value = Status.Failed(Status.Reason.UNSUPPORTED)
        }
        try {
            val chars = manager.getCameraExtensionCharacteristics(lens.openId)
            if (extension !in chars.supportedExtensions) return refuse("not offered")
            val shown = chars.getExtensionSupportedSizes(extension, SurfaceTexture::class.java).filter { it.width <= 1920 && abs(it.width * 3 - it.height * 4) < 40 }.maxByOrNull { it.area }
                ?: return refuse("no preview size")
            val size = chars.getExtensionSupportedSizes(extension, ImageFormat.JPEG).filter { abs(it.width * 3 - it.height * 4) < 60 }.maxByOrNull { it.area }
                ?: return refuse("no picture size")
            texture.setDefaultBufferSize(shown.width, shown.height)
            preview = Surface(texture)
            pictures = Tray(ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 3), ::onPicture)
            camera.createExtensionSession(
                ExtensionSessionConfiguration(extension, listOf(OutputConfiguration(preview!!), OutputConfiguration(pictures!!.surface)), executor, object : CameraExtensionSession.StateCallback() {
                    override fun onConfigured(s: CameraExtensionSession) {
                        if (mine != generation) return s.close()
                        phoneSession = s
                        manual = null
                        post(::repeat)
                        _status.value = Status.Live(lens, direct = false, Format.JPEG)
                    }

                    override fun onConfigureFailed(s: CameraExtensionSession) {
                        if (mine == generation) refuse("refused")
                    }
                }),
            )
        } catch (e: IllegalArgumentException) {
            refuse(e.message ?: "invalid")
        } catch (e: UnsupportedOperationException) {
            refuse(e.message ?: "unsupported")
        }
    }

    private fun CaptureRequest.Builder.allowed(turn: Int? = null) = apply {
        val lens = lens ?: return@apply
        val keys: Set<CaptureRequest.Key<*>> = runCatching { manager.getCameraExtensionCharacteristics(lens.openId).getAvailableCaptureRequestKeys(setup.extension!!) }.getOrDefault(emptySet())
        fun <T> put(key: CaptureRequest.Key<T>, value: T) { if (key in keys) this[key] = value }
        put(CaptureRequest.CONTROL_ZOOM_RATIO, zoomRatio(lens))
        put(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        controls.point?.let { put(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region(lens, it.x, it.y, 0.1f))) }
        controls.meteredAt?.let { put(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region(lens, it.x, it.y, 0.12f))) }
        if (lens.evStep > 0) put(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, (controls.ev / lens.evStep).roundToInt().coerceIn(lens.evSteps.first, lens.evSteps.last))
        if (turn != null) {
            put(CaptureRequest.JPEG_ORIENTATION, turn)
            put(CaptureRequest.JPEG_QUALITY, manner.quality.toByte())
        }
    }

    private fun CameraExtensionSession.repeatPreview() {
        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(preview!!) }.allowed().build()
        setRepeatingRequest(request, executor, object : CameraExtensionSession.ExtensionCaptureCallback() {
            override fun onCaptureResultAvailable(s: CameraExtensionSession, r: CaptureRequest, total: TotalCaptureResult) {
                val now = SystemClock.uptimeMillis()
                if (s !== phoneSession || now - lastShownAt < READOUT_MS) return
                lastShownAt = now
                val e = exposureOf(total)
                _telemetry.value = Telemetry(e?.timeNs, e?.iso, total[CaptureResult.LENS_FOCUS_DISTANCE], lens?.let { autoKelvin(it, total) }, _telemetry.value.meter)
            }
        })
    }

    private suspend fun takeByPhone(s: CameraExtensionSession, held: Int): Exposed {
        val lens = lens ?: throw CaptureException("The camera is not ready")
        val turn = Attitude.pictureRotation(lens.sensorOrientation, held, lens.front)
        val e = Expected(0, wantsPicture = true, wantsRaw = false)
        submitted++
        try {
            val request = s.device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply { addTarget(pictures!!.surface) }.allowed(turn).build()
            expected[-1L - generation] = e
            s.capture(request, executor, object : CameraExtensionSession.ExtensionCaptureCallback() {
                // The frames are in; what follows is computing.
                override fun onCaptureProcessStarted(s: CameraExtensionSession, r: CaptureRequest) { e.result.complete(null) }
                override fun onCaptureFailed(s: CameraExtensionSession, r: CaptureRequest) = e.fail(CaptureException("The phone did not take the picture"))
                override fun onCaptureSequenceAborted(s: CameraExtensionSession, id: Int) = e.fail(CaptureException("The phone gave up"))
            })
            withTimeout(PHONE_WAIT_MS * patience) { e.result.await() }
            return Exposed(1) { develop(e, lens, Route(false, Format.JPEG), turn) }
        } finally {
            submitted--
        }
    }

    companion object {
        private const val TAG = "CameraEngine"
        private val RAWS = setOf(Format.RAW_JPEG, Format.RAW)
        private const val READOUT_MS = 120L
        private const val FRAME_NS = 33_333_333L
        private const val FOCUS_WAIT_MS = 1200L
        private const val CAPTURE_WAIT_MS = 15_000L
        private const val PHONE_WAIT_MS = 30_000L
        private const val RAW_WAIT_MS = 5_000L
        private const val SETTLE_MS = 6_000L

        /** As many frames as a camera has under way at once. */
        private const val PIPELINE = 8
        private const val GREY_WAIT_MS = 450L

        fun exifTurn(turn: Int): Int = when (turn) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }

        fun extensionName(id: Int): String? = when (id) {
            CameraExtensionCharacteristics.EXTENSION_NIGHT -> "Night"
            CameraExtensionCharacteristics.EXTENSION_HDR -> "HDR"
            CameraExtensionCharacteristics.EXTENSION_BOKEH -> "Portrait"
            CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "Auto"
            else -> null
        }
    }
}
