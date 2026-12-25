package com.carnationcrab.aperture.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.MediaRecorder
import android.util.Log
import android.util.Range
import android.util.Size
import com.carnationcrab.aperture.core.Glass
import com.carnationcrab.aperture.core.KelvinScale
import com.carnationcrab.aperture.core.Mat3
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Optics
import com.carnationcrab.aperture.core.SensorColour
import kotlin.math.abs
import kotlin.math.hypot

enum class FilmSize(val width: Int, val height: Int, val label: String) { UHD(3840, 2160, "4K"), FHD(1920, 1080, "1080"), HD(1280, 720, "720") }

/**
 * One lens as the photographer chooses it. A Pixel presents its back lenses as a single camera that swaps
 * between them as it sees fit (a dark scene at 5× is quietly shot on the main lens and cropped), so each lens
 * is addressed by its own [physicalId] and stays the lens that was chosen.
 */
class Lens(
    val openId: String,
    val physicalId: String?,
    val chars: CameraCharacteristics,
    /** The camera that is opened; it alone knows about the flash and exposure compensation. */
    private val host: CameraCharacteristics,
    /** Full-frame equivalent focal length, crop included. */
    val mm: Int,
    /** Crop into the sensor: 1 is all of it. */
    val crop: Float = 1f,
    /** The zoom that brings the combined camera to this lens, if it cannot be addressed directly. */
    val hostZoom: Float = 1f,
) {
    val front: Boolean = host[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_FRONT

    /** Whether this is the lens the combined camera uses at its natural zoom, or a crop of it. */
    val main: Boolean = !front && physicalId != null && hostZoom == crop
    val key: String = "${if (front) "front" else "back"}-$mm"
    val sensorOrientation: Int = host[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90
    val activeArray: Rect = chars[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE] ?: Rect()
    val aperture: Double? = chars[CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES]?.firstOrNull()?.toDouble()
    val hasFlash: Boolean = host[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true
    val hasOis: Boolean = chars[CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION].has(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)

    /** Dioptres at the closest focus, 0 for a fixed lens. */
    val closestFocus: Float = chars[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f

    /** What the sensor can be set to by hand, or null if it cannot. */
    val limits: Metering.Limits? = run {
        val time = chars[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE]
        val iso = chars[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE]
        if (time == null || iso == null || !can(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)) null
        else Metering.Limits(time.lower, time.upper, iso.lower, iso.upper)
    }

    val evStep: Double = host[CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP]?.toDouble() ?: 0.0
    val evSteps: IntRange = host[CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE]?.let { it.lower..it.upper } ?: 0..0

    val colour: SensorColour? = if (can(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)) sensorColour(chars) else null
    val kelvins: KelvinScale? by lazy { colour?.let(::KelvinScale) }

    val noiseModes: IntArray = chars[CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES] ?: IntArray(0)
    val edgeModes: IntArray = chars[CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES] ?: IntArray(0)
    val afModes: IntArray = host[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES] ?: IntArray(0)
    val afRegions: Int = host[CameraCharacteristics.CONTROL_MAX_REGIONS_AF] ?: 0
    private val rates: List<Range<Int>> = host[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]?.toList().orEmpty()
    val aeRegions: Int = host[CameraCharacteristics.CONTROL_MAX_REGIONS_AE] ?: 0

    private val map = chars[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
    private val fullMap = chars[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION]
    private val shape: Double = if (activeArray.isEmpty) 4.0 / 3 else activeArray.width().toDouble() / activeArray.height()

    /** The largest picture in [format] with the sensor's own shape, or null if the phone does not write it. */
    fun pictureSize(format: Int): Size? = map?.getOutputSizes(format)?.takeIf { it.isNotEmpty() }?.let { sizes ->
        (sizes.filter { it.like(shape) }.ifEmpty { sizes.toList() }).maxByOrNull { it.area }
    }

    val jpegSize: Size? = pictureSize(ImageFormat.JPEG)
    val heicSize: Size? = pictureSize(ImageFormat.HEIC)
    val hdrSize: Size? = if (can(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT)) pictureSize(ImageFormat.JPEG_R) else null
    val yuvSize: Size? = pictureSize(ImageFormat.YUV_420_888)
    val rawSize: Size? = if (can(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)) {
        map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.area }
    } else null

    /** The sensor's every pixel, where the phone offers that to apps at all. */
    val fullJpegSize: Size? = fullMap?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.area }
    val fullRawSize: Size? = fullMap?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.area }

    private val screenSizes: List<Size> = map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
    val previewSize: Size = screenSizes.filter { it.width <= 1920 && it.height <= 1440 }
        .let { sizes -> sizes.filter { it.like(shape) }.ifEmpty { sizes } }.maxByOrNull { it.area } ?: Size(1440, 1080)
    val filmPreviewSize: Size = screenSizes.filter { it.width <= 1920 && it.height <= 1080 && it.like(16 / 9.0) }.maxByOrNull { it.area } ?: Size(1280, 720)
    val scanSize: Size? = map?.getOutputSizes(ImageFormat.YUV_420_888)?.filter { it.width in 960..1920 }?.minByOrNull { abs(it.width - 1280) }

    /** A frame rate that may slow down for a dark scene, so the preview stays clean. */
    val previewRate: Range<Int>? = rates.filter { it.upper == 30 }.minByOrNull { it.lower }

    /** Film sizes and the frame rates each can be shot at. */
    val films: Map<FilmSize, List<Int>> = FilmSize.entries.associateWith { f ->
        val size = Size(f.width, f.height)
        if (map?.getOutputSizes(MediaRecorder::class.java)?.contains(size) != true) return@associateWith emptyList()
        val quickest = map.getOutputMinFrameDuration(MediaRecorder::class.java, size).let { if (it <= 0) 30 else ((1e9 + 1e6) / it).toInt() }
        listOf(24, 25, 30, 60).filter { fps -> fps <= quickest + 1 && steadyRate(fps) != null }
    }.filterValues { it.isNotEmpty() }

    /** Exactly [fps], or failing that the narrowest range that ends there. */
    fun steadyRate(fps: Int): Range<Int>? = rates.filter { it.upper == fps }.maxByOrNull { it.lower }

    /** Slow motion belongs to the camera that is opened, not to one lens of it. */
    private val hostMap = host[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
    val slow: Map<FilmSize, List<Int>> = if (!host[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES].has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)) emptyMap()
    else FilmSize.entries.associateWith { f ->
        runCatching { hostMap?.getHighSpeedVideoFpsRangesFor(Size(f.width, f.height)) }.getOrNull().orEmpty()
            .filter { it.lower == it.upper }.map { it.upper }.filter { it >= 120 }.distinct().sorted()
    }.filterValues { it.isNotEmpty() }

    val hdrFilm: Boolean = chars[CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES]?.supportedProfiles?.contains(DynamicRangeProfiles.HLG10) == true

    /** Whether the preview may stay as it is while the film beside it is HDR. */
    val hdrFilmPlainPreview: Boolean = hdrFilm && chars[CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES]!!
        .getProfileCaptureRequestConstraints(DynamicRangeProfiles.HLG10).let { it.isEmpty() || DynamicRangeProfiles.STANDARD in it }

    val steadyModes: IntArray = host[CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES] ?: IntArray(0)
    val tonePoints: Int = chars[CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS] ?: 0
    val canCurve: Boolean = tonePoints >= 16 && chars[CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES].has(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
    val faces: Int = host[CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT] ?: 0
    val maxZoom: Float = host[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]?.upper ?: 1f
    val minZoom: Float = host[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]?.lower ?: 1f

    /** The glass itself, for depth of field. Null if the phone does not say. */
    val glass: Glass? = run {
        val focal = chars[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: return@run null
        val sensor = chars[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE] ?: return@run null
        aperture?.let { Glass(focal.toDouble(), it, hypot(sensor.width.toDouble(), sensor.height.toDouble()) / crop) }
    }

    /** Width of the opening light comes in by. A Moskva's is 30 mm; this is why a phone blurs so little. */
    val pupilMm: Double = (chars[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull()?.toDouble() ?: 6.9) / (aperture ?: 1.7)

    /** Distances on the barrel mean metres only if the maker measured them. */
    val focusMeasured: Boolean = chars[CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION].let {
        it == CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE || it == CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED
    }

    val capabilities: IntArray get() = chars[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES] ?: IntArray(0)
    val hardwareLevel: Int? get() = chars[CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL]

    private fun can(capability: Int) = chars[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES].has(capability)

    fun cropped(factor: Float) = Lens(openId, physicalId, chars, host, (mm * factor).toInt(), factor, hostZoom * factor)

    companion object {
        private const val TAG = "Lens"

        /** Back lenses from widest to longest, then the front one. */
        fun all(manager: CameraManager): List<Lens> {
            val ids = try {
                manager.cameraIdList
            } catch (e: CameraAccessException) {
                Log.w(TAG, "No cameras", e)
                return emptyList()
            }
            val found = ids.flatMap { id ->
                val host = manager.read(id) ?: return@flatMap emptyList()
                if (!host.usable()) return@flatMap emptyList()
                val physical = host.physicalCameraIds.takeIf { host[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_BACK }.orEmpty()
                val separate = physical.mapNotNull { p ->
                    val chars = manager.read(p)?.takeIf { it.usable() } ?: return@mapNotNull null
                    // Listed in its own right, it is simplest opened by itself.
                    if (p in ids) Lens(p, null, chars, chars, equivalent(chars)) else Lens(id, p, chars, host, equivalent(chars), hostZoom = 0f)
                }
                separate.ifEmpty { listOf(Lens(id, null, host, host, equivalent(host))) }
            }
            // The same glass is often listed more than once; the one with RAW is the one wanted.
            val back = found.filter { !it.front && it.jpegSize != null }.sortedByDescending { it.rawSize != null }
                .fold(emptyList<Lens>()) { kept, l -> if (kept.any { abs(it.mm - l.mm) <= it.mm * 0.08 }) kept else kept + l }
                .sortedBy { it.mm }
            val main = back.minByOrNull { abs(it.mm - 25) }
            val lenses = back.map { l ->
                if (l.physicalId == null || main == null) l
                else Lens(l.openId, l.physicalId, l.chars, manager.read(l.openId) ?: l.chars, l.mm, hostZoom = l.mm.toFloat() / main.mm)
            }.toMutableList()
            // The middle of the main sensor, at a natural focal length.
            lenses.indexOfFirst { it.mm == main?.mm }.takeIf { it >= 0 }?.let { i ->
                val maxCrop = main!!.chars[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]?.upper ?: 1f
                if (maxCrop >= 2f && lenses.none { abs(it.mm - main.mm * 2) < 12 }) lenses.add(i + 1, lenses[i].cropped(2f))
            }
            return lenses.sortedBy { it.mm } + listOfNotNull(found.filter { it.front && it.jpegSize != null }.maxByOrNull { it.jpegSize!!.width })
        }

        private fun CameraManager.read(id: String): CameraCharacteristics? = try {
            getCameraCharacteristics(id)
        } catch (e: CameraAccessException) {
            Log.w(TAG, "Camera $id", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Camera $id", e)
            null
        }

        private fun CameraCharacteristics.usable() =
            this[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES].has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)

        private fun equivalent(c: CameraCharacteristics): Int {
            val focal = c[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: return 0
            val sensor = c[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE] ?: return focal.toInt()
            val pixels = c[CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE]
            val active = c[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]
            // The physical size is of every pixel; only the active ones make the picture.
            val sx = if (pixels != null && active != null) active.width().toFloat() / pixels.width else 1f
            val sy = if (pixels != null && active != null) active.height().toFloat() / pixels.height else 1f
            return Optics.equivalentMm(focal, sensor.width * sx, sensor.height * sy)
        }

        private fun sensorColour(c: CameraCharacteristics): SensorColour? {
            val light1 = kelvin(c[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1]) ?: return null
            val colour1 = c[CameraCharacteristics.SENSOR_COLOR_TRANSFORM1]?.mat() ?: return null
            val forward1 = c[CameraCharacteristics.SENSOR_FORWARD_MATRIX1]?.mat() ?: return null
            val calibration1 = c[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1]?.mat() ?: Mat3.IDENTITY
            return SensorColour(
                light1,
                kelvin(c[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2]?.toInt()) ?: light1,
                colour1,
                c[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2]?.mat() ?: colour1,
                forward1,
                c[CameraCharacteristics.SENSOR_FORWARD_MATRIX2]?.mat() ?: forward1,
                calibration1,
                c[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2]?.mat() ?: calibration1,
            )
        }

        private fun ColorSpaceTransform.mat() = Mat3(DoubleArray(9) { getElement(it % 3, it / 3).toDouble() })

        private fun kelvin(light: Int?): Double? = when (light) {
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2856.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_B -> 4874.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_C -> 6774.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5003.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT -> 5503.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65 -> 6504.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75 -> 7504.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLUORESCENT, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_COOL_WHITE_FLUORESCENT -> 4230.0
            else -> null
        }
    }
}

internal fun IntArray?.has(v: Int) = this != null && v in this
internal val Size.area: Long get() = width.toLong() * height
private fun Size.like(shape: Double) = abs(width.toDouble() / height - shape) < 0.03
