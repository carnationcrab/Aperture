package com.carnationcrab.aperture.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.carnationcrab.aperture.BuildConfig
import com.carnationcrab.aperture.camera.Flicker
import com.carnationcrab.aperture.core.Names
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.Settings
import com.carnationcrab.aperture.data.VolumeKeys

@Composable
fun SettingsScreen(s: Settings, report: () -> String, change: ((Settings) -> Settings) -> Unit, onLocation: (Boolean) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Body.Black).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back to the camera", onBack)
            Text("Settings", color = Body.White, style = Type.Title)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Heading("Exposure")
            Pick("Slowest automatic shutter", listOf(null, 30, 60, 125, 250, 500, 1000).map { d -> d?.let { Stops.SECOND / it } }, s.slowestAutoNs, { it?.let(Stops::formatShutter) ?: "Phone decides" }) { v -> change { it.copy(slowestAutoNs = v) } }
            Pick("Highest automatic ISO", listOf(null, 200, 400, 800, 1600, 3200, 6400), s.highestAutoIso, { it?.toString() ?: "Phone decides" }) { v -> change { it.copy(highestAutoIso = v) } }
            Note("With either limit set, Aperture meters the light itself.")
            Pick("Lamp flicker", Flicker.entries, s.flicker, Flicker::label) { v -> change { it.copy(flicker = v) } }
            Toggle("Shutter as an angle in video", s.angle) { v -> change { it.copy(angle = v) } }

            Heading("Lens")
            Toggle("Keep the lens I choose", s.directLens, "Wide and long lenses are addressed directly. Off, they get more of the phone's own processing, but in dim light or close up it may crop the main lens instead.") { v -> change { it.copy(directLens = v) } }
            Toggle("Stabilise photos", s.stabilise, "Turn off on a tripod.") { v -> change { it.copy(stabilise = v) } }
            Toggle("Find faces", s.faces, "Focus and exposure follow the largest.") { v -> change { it.copy(faces = v) } }

            Heading("Controls")
            Pick("Volume keys", VolumeKeys.entries, s.volume, VolumeKeys::label) { v -> change { it.copy(volume = v) } }
            Toggle("Remember manual settings", s.keepControls, "Off, every start is automatic.") { v -> change { it.copy(keepControls = v) } }
            Toggle("Shutter sound", s.sound) { v -> change { it.copy(sound = v) } }
            Toggle("Full brightness", s.bright, "For sunlight.") { v -> change { it.copy(bright = v) } }

            Heading("Files")
            Pick("JPG quality", listOf(85, 90, 95, 97, 100), s.quality, { "$it" }) { v -> change { it.copy(quality = v) } }
            Entry("File name starts with", s.prefix, "AP_") { v -> change { it.copy(prefix = Names.cleanPrefix(v)) } }
            Entry("Artist", s.artist, "Your name") { v -> change { it.copy(artist = v.take(80)) } }
            Entry("Copyright", s.copyright, "\u00A9 2026 Your name") { v -> change { it.copy(copyright = v.take(120)) } }
            Note("Artist and copyright are written into JPGs.")
            Toggle("Location in photos", s.location, "Asks Android for your location while the camera is open.", onLocation)

            Heading("This phone")
            var shown by remember { mutableStateOf(false) }
            val context = LocalContext.current
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { shown = !shown }, verticalAlignment = Alignment.CenterVertically) {
                Text("Camera report", Modifier.weight(1f), Body.White, style = Type.Body)
                Text(if (shown) "Hide" else "Show", color = Body.Grey, style = Type.Small)
            }
            if (shown) {
                val text = remember { report() }
                Text(text, Modifier.fillMaxWidth().background(Body.Panel, RoundedCornerShape(4.dp)).padding(12.dp), Body.Grey, style = Type.Label.copy(lineHeight = Type.Body.lineHeight * 0.8f))
                Action("Copy report", { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Camera report", text)) }, quiet = true)
            }
            Note("Aperture ${BuildConfig.VERSION_NAME}. It has no access to the network.")
            Box(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 26.dp, bottom = 4.dp).semantics { heading() }, Body.Grey, style = Type.Small)

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(vertical = 6.dp), Body.Grey, style = Type.Small)

@Composable
private fun Toggle(label: String, on: Boolean, about: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, color = Body.White, style = Type.Body)
            if (about != null) Text(about, color = Body.Grey, style = Type.Small)
        }
        Switch(on, null, colors = SwitchDefaults.colors(checkedThumbColor = Body.Black, checkedTrackColor = Body.White, uncheckedThumbColor = Body.Grey, uncheckedTrackColor = Body.Black, uncheckedBorderColor = Body.Dim))
    }
}

@Composable
private fun <T> Pick(label: String, options: List<T>, chosen: T, show: (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.DropdownList) { open = true }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), Body.White, style = Type.Body)
        Box {
            Text(show(chosen), color = Body.Grey, style = Type.Body)
            DropdownMenu(open, { open = false }) {
                for (o in options) DropdownMenuItem({ Text(show(o), color = if (o == chosen) Body.White else Body.Grey, style = Type.Body) }, { open = false; onChoose(o) })
            }
        }
    }
}

@Composable
private fun Entry(label: String, value: String, example: String, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = Body.White, style = Type.Body)
        BasicTextField(
            text, { text = it; onChange(it) }, Modifier.fillMaxWidth().padding(top = 6.dp).border(1.dp, Body.Line, RoundedCornerShape(4.dp)).padding(12.dp).semantics { contentDescription = label },
            textStyle = Type.Body.copy(color = Body.White), singleLine = true, cursorBrush = SolidColor(Body.Hand), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words),
            decorationBox = { field -> Box { if (text.isEmpty()) Text(example, color = Body.Dim, style = Type.Body); field() } },
        )
    }
}
