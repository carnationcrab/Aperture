package com.carnationcrab.aperture.camera

import android.hardware.camera2.CameraMetadata
import android.os.Build
import com.carnationcrab.aperture.core.Focus
import com.carnationcrab.aperture.core.Stops

/** What this phone lets an app do with each lens, in plain text: the first thing to look at if a control is missing. */
fun cameraReport(lenses: List<Lens>, phoneModes: (Lens) -> List<Int>): String = buildString {
    append("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})\n")
    if (lenses.isEmpty()) append("No cameras found.\n")
    for (l in lenses) {
        append("\n${if (l.front) "Front" else "Back"} ${l.mm} mm${if (l.crop != 1f) " (crop ${l.crop}x)" else ""}\n")
        append("  Camera ${l.openId}${l.physicalId?.let { ", lens $it" } ?: ""}, level ${level(l.hardwareLevel)}\n")
        append("  Aperture ${l.aperture?.let { "f/%.2f".format(it) } ?: "unknown"}, stabilised ${yes(l.hasOis)}, flash ${yes(l.hasFlash)}, zoom ${l.minZoom} to ${l.maxZoom}\n")
        append("  Shutter ${l.limits?.let { "${Stops.formatShutter(it.minTimeNs)} to ${Stops.formatShutter(it.maxTimeNs)}" } ?: "automatic only"}\n")
        append("  ISO ${l.limits?.let { "${it.minIso} to ${it.maxIso}" } ?: "automatic only"}\n")
        append("  Focus ${if (l.closestFocus > 0) "from ${Focus.format(l.closestFocus)}${if (l.focusMeasured) "" else " (not calibrated)"}" else "fixed"}, white balance by hand ${yes(l.colour != null)}, tone curve ${yes(l.canCurve)}\n")
        append("  JPEG ${l.jpegSize ?: "none"}, RAW ${l.rawSize ?: "none"}, HEIC ${l.heicSize ?: "none"}, Ultra HDR ${l.hdrSize ?: "none"}\n")
        append("  Full resolution: JPEG ${l.fullJpegSize ?: "not offered to apps"}, RAW ${l.fullRawSize ?: "not offered to apps"}\n")
        append("  Film ${films(l.films)}, HDR ${yes(l.hdrFilm)}\n  Slow motion ${films(l.slow)}\n")
        append("  The phone's own modes: ${phoneModes(l).mapNotNull(CameraEngine::extensionName).joinToString().ifEmpty { "none" }}\n")
        append("  Capabilities ${l.capabilities.joinToString(" ")}\n")
    }
}

private fun films(f: Map<FilmSize, List<Int>>) = f.entries.joinToString("; ") { (s, r) -> "${s.label} at ${r.joinToString("/")}" }.ifEmpty { "none" }
private fun yes(v: Boolean) = if (v) "yes" else "no"

private fun level(v: Int?) = when (v) {
    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "3"
    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "external"
    else -> "unknown"
}
