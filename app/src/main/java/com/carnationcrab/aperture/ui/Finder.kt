package com.carnationcrab.aperture.ui

import com.carnationcrab.aperture.camera.Code
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Held
import com.carnationcrab.aperture.camera.Lens
import com.carnationcrab.aperture.camera.Levels
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.Reading
import com.carnationcrab.aperture.camera.Status
import com.carnationcrab.aperture.camera.Telemetry
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Moskva
import com.carnationcrab.aperture.core.Pattern
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.Drive
import com.carnationcrab.aperture.data.Settings
import com.carnationcrab.aperture.data.Taken
import kotlin.math.roundToInt

/**
 * All the viewfinder shows. What changes many times a second is handed on as a function and read only where it is
 * drawn, so the rest is left alone.
 */
class Finder(
    val settings: Settings,
    val controls: Controls,
    val lenses: List<Lens>,
    val lens: Lens?,
    val status: Status,
    val release: Release = Release.Ready,
    val latest: Taken? = null,
    val saving: Int = 0,
    val notice: String? = null,
    val code: Code? = null,
    val phoneModes: List<Int> = emptyList(),
    val telemetry: () -> Telemetry = { Telemetry() },
    val reading: () -> Reading? = { null },
    val held: () -> Held = { Held() },
    val levels: () -> Levels? = { null },
    val filmed: () -> Long = { 0L },
) {
    val mode get() = settings.mode
    val live get() = status as? Status.Live

    /** The film being shot, where the lens cannot do all that is set. */
    val film get() = live?.film ?: settings.film

    /** The shutter set by hand, as it is used: a film's cannot be longer than a frame. */
    val shutterNs get() = controls.shutterNs?.let { if (mode == Mode.VIDEO) minOf(it, Stops.SECOND / film.fps) else it }
    val busy get() = release != Release.Ready

    /** Whether shutter and ISO can be set in this mode at all. */
    val byHand get() = lens?.limits != null && mode != Mode.SLOW && mode != Mode.NIGHT && mode != Mode.MOSKVA && mode != Mode.SCAN

    /** Whether this app rather than the phone works out the exposure. */
    val ownExposure get() = byHand && (!controls.autoExposure || !settings.manner.caps.none || settings.pattern == Pattern.HIGHLIGHT)

    /** The letter on a mode dial. The aperture is fixed, so there is no A. */
    val program get() = when {
        controls.manualExposure -> "M"
        controls.shutterNs != null -> "S"
        controls.iso != null -> "ISO"
        else -> "P"
    }

    val mm: Int? get() = lens?.let { l -> (l.mm * controls.zoom).roundToInt() }

    fun shutter(ns: Long) = if (mode == Mode.VIDEO && settings.angle) Stops.formatAngle(ns, film.fps) else Stops.formatShutter(ns)

    /** It needs a lens that focuses and exposes as it is told. */
    val canBeMoskva get() = lenses.any { !it.front && it.limits != null && it.closestFocus > 0 }

    val moskva get() = mode == Mode.MOSKVA

    /** The light on the scene as metered, at ISO 100. */
    fun light(): Double? {
        val t = telemetry()
        val aperture = lens?.aperture ?: return null
        return Metering.lightValue(Metering.Exposure(t.shutterNs ?: return null, t.iso ?: return null), aperture) + if (settings.moskva.byHand) 0.0 else controls.ev
    }

    /** What a Moskva would be set to now, by hand or by the meter. */
    fun moskvaExposure(): Moskva.Exposure? = light()?.let { settings.moskva.run { Moskva.expose(it, film.iso, iris, time) } }

    /** The shape of the picture to come. */
    val aspect get() = when (mode) { Mode.PHOTO -> settings.aspect; Mode.MOSKVA -> settings.moskva.negative.aspect; else -> Aspect.FULL }

    val long get() = mode == Mode.PHOTO && settings.drive.drive == Drive.LONG
}

interface FinderActions {
    fun controls(change: (Controls) -> Controls) = Unit
    fun setting(change: (Settings) -> Settings) = Unit
    fun mode(mode: Mode) = Unit
    fun lens(lens: Lens) = Unit
    fun zoom(by: Float) = Unit
    fun press() = Unit
    fun lift() = Unit
    fun pause() = Unit
    fun still() = Unit
    fun retry() = Unit
    fun grey() = Unit
    fun recall(i: Int) = Unit
    fun remember(i: Int) = Unit
    fun soundCheck(on: Boolean) = Unit
    fun turningFocus(on: Boolean) = Unit
    fun dismiss() = Unit
    fun forgetCode() = Unit
    fun review() = Unit
    fun settings() = Unit
}
