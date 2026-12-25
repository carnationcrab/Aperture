package com.carnationcrab.aperture.camera

import com.carnationcrab.aperture.core.Blend
import com.carnationcrab.aperture.core.Curve
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Pattern
import java.io.OutputStream
import kotlinx.serialization.Serializable

enum class Mode(val label: String) {
    SLOW("Slow"), LAPSE("Lapse"), VIDEO("Video"), PHOTO("Photo"), MOSKVA("Moskva"), NIGHT("Night"), SCAN("Scan");

    val films get() = this == VIDEO || this == SLOW || this == LAPSE
}

enum class Flash(val label: String) { OFF("Off"), AUTO("Auto"), ON("On"), TORCH("Torch") }

/** Continuous follows what moves; single focuses once where you touch and stays. */
enum class AutoFocus(val label: String) { CONTINUOUS("AF-C"), SINGLE("AF-S") }

@Serializable
data class Point(val x: Float, val y: Float)

/** What the photographer has set by hand. Null means automatic. */
@Serializable
data class Controls(
    val shutterNs: Long? = null,
    val iso: Int? = null,
    val ev: Double = 0.0,
    /** Dioptres. */
    val focus: Float? = null,
    val kelvin: Int? = null,
    val tint: Int = 0,
    val flash: Flash = Flash.OFF,
    /** Crop into the chosen lens. */
    val zoom: Float = 1f,
    /** Where to focus, 0–1 on the upright preview. */
    val point: Point? = null,
    /** Where to meter, if not at [point]. */
    val meterPoint: Point? = null,
    val focusLocked: Boolean = false,
    val exposureLocked: Boolean = false,
    val whiteLocked: Boolean = false,
) {
    val autoExposure get() = shutterNs == null && iso == null
    val manualExposure get() = shutterNs != null && iso != null
    val anyByHand get() = !autoExposure || ev != 0.0 || focus != null || kelvin != null || exposureLocked || whiteLocked
    val meteredAt get() = meterPoint ?: point

    /** Without what belongs to one moment only. */
    fun lasting() = copy(point = null, meterPoint = null, focusLocked = false, exposureLocked = false, whiteLocked = false)
}

enum class Format(val label: String) { RAW_JPEG("RAW+JPG"), RAW("RAW"), JPEG("JPG"), HEIC("HEIC"), HDR("Ultra HDR"), FULL("Full JPG"), FULL_RAW("Full RAW") }

enum class Level(val label: String) { OFF("Off"), LOW("Low"), HIGH("High") }

/** How the phone turns light into a finished picture. RAW files never carry any of it. */
@Serializable
data class Look(
    val curve: Curve = Curve.PHONE,
    /** −5 to 5. */
    val contrast: Int = 0,
    val shadows: Int = 0,
    val saturation: Int = 0,
    val mono: Boolean = false,
    val sharpening: Level = Level.HIGH,
    val noise: Level = Level.HIGH,
) {
    val ownCurve get() = curve != Curve.PHONE || contrast != 0 || shadows != 0
    val colour get() = if (mono) 0.0 else 1 + saturation * 0.12
    val ownColour get() = mono || saturation != 0
}

enum class Steady(val label: String) { OFF("Off"), LENS("Lens"), FULL("Full") }
enum class Flicker(val label: String) { AUTO("Auto"), HZ50("50 Hz"), HZ60("60 Hz"), OFF("Off") }
enum class Codec(val label: String) { HEVC("HEVC"), AVC("H.264"), HDR("HEVC HDR") }

@Serializable
data class Film(
    val size: FilmSize = FilmSize.UHD,
    val fps: Int = 30,
    val codec: Codec = Codec.HEVC,
    /** Of the usual rate for the size: 1 is normal. */
    val quality: Float = 1f,
    val steady: Steady = Steady.FULL,
    val slowFps: Int = 240,
    /** Between frames of a time lapse. */
    val lapseMs: Long = 2000,
    val sound: Boolean = true,
    /** Decibels added to the microphone. */
    val gain: Int = 0,
    val rawMic: Boolean = false,
) {
    /** Bits a second. 4K at 30 frames is 72 Mb/s in HEVC, about twice what phones usually give it. */
    fun bitRate(size: FilmSize, fps: Int): Int {
        val perPixel = if (codec == Codec.AVC) 0.40 else 0.29
        val rate = size.width.toDouble() * size.height * fps.coerceAtMost(60) * perPixel * (if (fps > 30) 0.75 else 1.0)
        return (rate * quality).toLong().coerceIn(4_000_000, 240_000_000).toInt()
    }
}

/** How the session is set up; a change means configuring it again. */
data class Setup(
    val mode: Mode = Mode.PHOTO,
    val format: Format = Format.RAW_JPEG,
    /** Address the chosen lens itself rather than let the phone pick one for the zoom. */
    val direct: Boolean = true,
    /** A long exposure put together from frames. */
    val stack: Boolean = false,
    val film: Film = Film(),
    /** A mode of the phone's own processing, from CameraExtensionCharacteristics. */
    val extension: Int? = null,
)

/** What can change while the camera runs without setting it up again. */
data class Manner(
    val look: Look = Look(),
    val pattern: Pattern = Pattern.EVALUATIVE,
    val caps: Metering.Caps = Metering.Caps(),
    val focusing: AutoFocus = AutoFocus.CONTINUOUS,
    val faces: Boolean = true,
    val stabilise: Boolean = true,
    val flicker: Flicker = Flicker.AUTO,
    val quality: Int = 97,
)

class Face(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** What the camera is doing now, for the read-outs. */
data class Telemetry(
    val shutterNs: Long? = null,
    val iso: Int? = null,
    val focus: Float? = null,
    val kelvin: Int? = null,
    /** Stops over (+) or under (−) a middle exposure as metered. */
    val meter: Double? = null,
    val focused: Boolean? = null,
    val gainStops: Double = 0.0,
    val faces: List<Face> = emptyList(),
)

sealed interface Status {
    data object Off : Status
    data object Starting : Status
    /**
     * [direct] when the picture is certain to come from [lens] itself. [format] and [film] are what is really being
     * written, which may be less than was asked for.
     */
    data class Live(val lens: Lens, val direct: Boolean, val format: Format, val film: Film? = null, val hdr: Boolean = false) : Status
    data class Failed(val reason: Reason) : Status
    enum class Reason { IN_USE, DISABLED, BROKEN, UNSUPPORTED }
}

/** One picture of a series, as it differs from the settings. */
data class Frame(val exposure: Metering.Exposure? = null, val focus: Float? = null)

/** One picture straight from the camera, not yet anywhere safe. */
class Shot(
    val index: Int,
    val picture: ByteArray?,
    val pictureMime: String,
    /** Writes the DNG; null when there is no RAW. */
    val writeRaw: ((OutputStream) -> Unit)?,
    /** Quarter turns clockwise, for a picture whose file does not say so itself. */
    val turn: Int? = null,
    val about: About? = null,
    /** Where the lens says it stood, in dioptres. */
    val focus: Float? = null,
    private val release: () -> Unit = {},
) : AutoCloseable {
    override fun close() = release()
}

/** What a picture made here, rather than by the phone, must be told about itself. */
class About(val shutterNs: Long?, val iso: Int?, val aperture: Double?, val focalMm: Float?, val equivalentMm: Int?)

class CaptureException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * How to gather a long exposure. [exposure] and [focus] stand in for the settings where given; [most] ends it after so
 * many frames.
 */
data class StackPlan(val totalMs: Long, val blend: Blend, val exposure: Metering.Exposure? = null, val focus: Float? = null, val most: Int = Int.MAX_VALUE)
