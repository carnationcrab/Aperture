package com.carnationcrab.aperture.ui

import android.opengl.GLSurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carnationcrab.aperture.KeyListener
import com.carnationcrab.aperture.camera.Aids
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Held
import com.carnationcrab.aperture.camera.Lens
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.PreviewRenderer
import com.carnationcrab.aperture.camera.heldFlow
import com.carnationcrab.aperture.core.Moskva
import com.carnationcrab.aperture.data.Settings
import com.carnationcrab.aperture.data.VolumeKeys
import kotlin.math.roundToInt

@Composable
fun CameraScreen(model: CameraModel, onMode: (Mode) -> Unit, onReview: () -> Unit, onSettings: () -> Unit) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val lens by model.lens.collectAsStateWithLifecycle()
    val controls by model.controls.collectAsStateWithLifecycle()
    val status by model.engine.status.collectAsStateWithLifecycle()
    val telemetry = model.engine.telemetry.collectAsStateWithLifecycle()
    val reading = model.reading.collectAsStateWithLifecycle()
    val levels = model.microphone.levels.collectAsStateWithLifecycle()
    val filmed = model.filmed.collectAsStateWithLifecycle()
    val release by model.release.collectAsStateWithLifecycle()
    val taken by model.taken.collectAsStateWithLifecycle()
    val saving by model.saving.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val code by model.code.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val held = remember(context) { heldFlow(context) }.collectAsStateWithLifecycle(Held())
    var turning by remember { mutableStateOf(false) }
    var ranging by remember { mutableStateOf(false) }

    LifecycleResumeEffect(model) {
        model.show()
        onPauseOrDispose { model.hide() }
    }
    val volume = settings?.volume
    DisposableEffect(volume) {
        val keys = context as? KeyListener
        keys?.onKey = { key, down -> handle(model, volume ?: VolumeKeys.VOLUME, key, down) { held.value.quarter } }
        onDispose { keys?.onKey = null }
    }

    val s = settings ?: return Box(Modifier.fillMaxSize().background(Body.Black))
    val actions = remember(model, onReview, onSettings) {
        object : FinderActions {
            override fun controls(change: (Controls) -> Controls) = model.set(change)
            override fun setting(change: (Settings) -> Settings) = model.setting(change)
            override fun mode(mode: Mode) = onMode(mode)
            override fun lens(lens: Lens) = model.choose(lens)
            override fun zoom(by: Float) = model.zoom(by)
            override fun press() = model.press { held.value.quarter }
            override fun lift() = model.lift { held.value.quarter }
            override fun pause() = model.pauseFilm()
            override fun still() = model.still(held.value.quarter)
            override fun retry() = model.retry()
            override fun grey() = model.grey()
            override fun recall(i: Int) = model.recall(i)
            override fun remember(i: Int) = model.remember(i)
            override fun soundCheck(on: Boolean) = model.soundCheck(on)
            override fun turningFocus(on: Boolean) { turning = on }
            override fun ranging(on: Boolean) { ranging = on }
            override fun dismiss() = model.unsay()
            override fun forgetCode() = model.forgetCode()
            override fun review() = onReview()
            override fun settings() = onSettings()
        }
    }
    val f = Finder(
        s, controls, model.lenses, if (s.mode == Mode.MOSKVA) model.moskvaLens else lens, status, release, taken.firstOrNull(), saving, notice, code, remember(lens) { lens?.let(model.engine::phoneModes).orEmpty() },
        { telemetry.value }, { reading.value }, { held.value }, { levels.value }, { filmed.value },
    )
    Viewfinder(f, actions, thumb = { m -> taken.firstOrNull()?.let { Thumb(it, m) } }) { modifier ->
        val gain by remember { derivedStateOf { telemetry.value.gainStops.toFloat() } }
        val look = s.look
        // Where the camera already colours the preview, the shader must not do it twice.
        val coloured = controls.kelvin != null || release is Release.Filming || release is Release.Gathering
        val t = s.tools
        // The finder is plain glass. The rangefinder's two images part by the angle the scene has across its base.
        val apart by remember(s.moskva.distance) { derivedStateOf { (telemetry.value.focus?.let { it - s.moskva.dioptres.toFloat() } ?: 0f) * Moskva.RANGEFINDER } }
        if (s.mode == Mode.MOSKVA) Preview(model, modifier, Aids(rangefinder = if (ranging) apart else null))
        else Preview(
            model, modifier,
            Aids(
                peaking = t.peaking.rgb.takeIf { controls.focus != null }, zebra = t.zebra?.let { (it / 100f).coerceAtMost(0.985f) }, falseColour = t.falseColour,
                loupe = if (turning && t.loupe) 4f else 1f, loupeX = controls.point?.x ?: 0.5f, loupeY = controls.point?.y ?: 0.5f,
                gainStops = if (release is Release.Gathering) 0f else gain, saturation = if (s.mode == Mode.NIGHT) 1f else if (look.mono) 0f else if (coloured) 1f else look.colour.toFloat(),
            ),
        )
    }
}

/** The volume keys as set, and the camera and headset buttons as shutter always. Returns whether the key was used. */
private fun handle(model: CameraModel, volume: VolumeKeys, key: Int, down: Boolean, quarter: () -> Int): Boolean {
    val up = key == android.view.KeyEvent.KEYCODE_VOLUME_UP
    val isVolume = up || key == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
    if (!isVolume || volume == VolumeKeys.SHUTTER) {
        if (down) model.press(quarter) else model.lift(quarter)
        return true
    }
    when (volume) {
        VolumeKeys.ZOOM -> if (down) model.zoom(if (up) 1.1f else 1 / 1.1f)
        VolumeKeys.EXPOSURE -> if (down) model.set { it.copy(ev = ((it.ev * 3).roundToInt() + if (up) 1 else -1).coerceIn(-12, 12) / 3.0) }
        else -> return false
    }
    return true
}

/** The camera's picture. A GLSurfaceView, so frames reach the screen without waiting for the interface. */
@Composable
private fun Preview(model: CameraModel, modifier: Modifier, aids: Aids) {
    var view by remember { mutableStateOf<GLSurfaceView?>(null) }
    var renderer by remember { mutableStateOf<PreviewRenderer?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { c ->
            GLSurfaceView(c).apply {
                setEGLContextClientVersion(2)
                keepScreenOn = true
                val r = PreviewRenderer(onTexture = model::onTexture, onFrame = ::requestRender, onReading = model::onReading)
                setRenderer(r)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                renderer = r
                view = this
            }
        },
        update = {
            renderer?.aids = aids
            it.requestRender()
        },
    )
    val current = view ?: return
    LifecycleResumeEffect(current) {
        current.onResume()
        onPauseOrDispose { current.onPause() }
    }
}
