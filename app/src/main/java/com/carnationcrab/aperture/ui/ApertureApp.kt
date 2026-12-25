package com.carnationcrab.aperture.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.camera.cameraReport

enum class Screen { CAMERA, REVIEW, SETTINGS }

@Composable
fun ApertureApp(asked: Mode?, onAnswered: () -> Unit, locked: Boolean, brighten: (Boolean) -> Unit) {
    val context = LocalContext.current
    fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(has(Manifest.permission.CAMERA)) }
    // Permission may be given in Android's settings while the app is behind them.
    LifecycleResumeEffect(Unit) {
        allowed = has(Manifest.permission.CAMERA)
        onPauseOrDispose { }
    }
    if (!allowed) return Welcome(locked) { allowed = it }

    val model = viewModel<CameraModel>(factory = viewModelFactory { initializer { CameraModel(context.applicationContext, asked, if (locked) System.currentTimeMillis() else 0) } })
    val settings by model.settings.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(Screen.CAMERA) }
    LaunchedEffect(settings?.bright) { brighten(settings?.bright == true) }

    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) model.say("Films will be silent. Allow the microphone in Android's settings for sound.")
        model.mode(Mode.VIDEO)
    }
    val place = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        if (answers.values.any { it }) model.setting { it.copy(location = true) }
    }
    fun mode(m: Mode) {
        if (m == Mode.VIDEO && !has(Manifest.permission.RECORD_AUDIO) && settings?.film?.sound == true && !locked) microphone.launch(Manifest.permission.RECORD_AUDIO) else model.mode(m)
    }
    LaunchedEffect(asked, settings != null) {
        if (asked != null && settings != null) {
            screen = Screen.CAMERA
            mode(asked)
            onAnswered()
        }
    }

    when (screen) {
        Screen.CAMERA -> CameraScreen(model, ::mode, { screen = Screen.REVIEW }, { screen = Screen.SETTINGS })
        Screen.REVIEW -> {
            val taken by model.taken.collectAsStateWithLifecycle()
            ReviewScreen(taken, locked, model::delete) { screen = Screen.CAMERA }
        }
        Screen.SETTINGS -> settings?.let { s ->
            SettingsScreen(s, { cameraReport(model.lenses, model.engine::phoneModes) }, model::setting, { wanted ->
                if (wanted && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) place.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                else model.setting { it.copy(location = wanted) }
            }) { screen = Screen.CAMERA }
        }
    }
}

@Composable
private fun Welcome(locked: Boolean, onAnswer: (Boolean) -> Unit) {
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Refused for good, Android no longer asks; only its settings can change that.
        refused = !ok && (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
        onAnswer(ok)
    }
    Column(Modifier.fillMaxSize().background(Body.Black).systemBarsPadding().padding(32.dp), Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.Bottom)) {
        Text("Aperture", color = Body.White, style = Type.Title.copy(fontSize = Type.Title.fontSize * 1.8f))
        Text(
            if (locked) "Unlock the phone and open Aperture once, to let it use the camera."
            else "It needs the camera, and nothing else to begin with. Pictures go to DCIM/Camera on this phone. The app has no access to the network.",
            color = Body.Grey, style = Type.Body,
        )
        if (!locked) Action(if (refused) "Open Android's settings" else "Allow the camera", {
            if (refused) context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) else ask.launch(Manifest.permission.CAMERA)
        })
    }
}
