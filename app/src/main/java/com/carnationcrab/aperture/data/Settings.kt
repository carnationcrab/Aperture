package com.carnationcrab.aperture.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.carnationcrab.aperture.camera.AutoFocus
import com.carnationcrab.aperture.camera.Controls
import com.carnationcrab.aperture.camera.Film
import com.carnationcrab.aperture.camera.Flicker
import com.carnationcrab.aperture.camera.Format
import com.carnationcrab.aperture.camera.Look
import com.carnationcrab.aperture.camera.Manner
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.core.Aspect
import com.carnationcrab.aperture.core.Blend
import com.carnationcrab.aperture.core.Emulsion
import com.carnationcrab.aperture.core.Metering
import com.carnationcrab.aperture.core.Negative
import com.carnationcrab.aperture.core.Pattern
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Drive(val label: String) { SINGLE("Single"), BURST("Burst"), BRACKET("Bracket"), FOCUS("Focus"), INTERVAL("Interval"), LONG("Long") }

@Serializable
data class DriveSettings(
    val drive: Drive = Drive.SINGLE,
    val timer: Int = 0,
    val bracketFrames: Int = 3,
    val bracketStep: Double = 1.0,
    val focusFrames: Int = 8,
    /** Dioptres; null is the closest the lens can focus. */
    val focusNear: Float? = null,
    val focusFar: Float = 0f,
    val intervalSeconds: Int = 5,
    /** 0 goes on until stopped. */
    val intervalFrames: Int = 0,
    val longSeconds: Int = 10,
    val longBlend: Blend = Blend.AVERAGE,
)

enum class Grid(val label: String) { OFF("Off"), THIRDS("Thirds"), GOLDEN("Golden"), CROSS("Cross"), DIAGONAL("Diagonal"), SQUARE("4 \u00D7 4") }
enum class Scope(val label: String) { OFF("Off"), HISTOGRAM("Histogram"), WAVEFORM("Waveform") }
enum class Peaking(val label: String, val rgb: Int?) { OFF("Off", null), RED("Red", 0xFF3B30), YELLOW("Yellow", 0xFFE600), BLUE("Blue", 0x2E9BFF), WHITE("White", 0xFFFFFF) }

@Serializable
data class Tools(
    val grid: Grid = Grid.THIRDS,
    val level: Boolean = true,
    val scope: Scope = Scope.HISTOGRAM,
    val peaking: Peaking = Peaking.YELLOW,
    /** Per cent of full brightness; null for none. */
    val zebra: Int? = null,
    val falseColour: Boolean = false,
    val loupe: Boolean = true,
)

enum class VolumeKeys(val label: String) { SHUTTER("Shutter"), ZOOM("Zoom"), EXPOSURE("Exposure"), VOLUME("Volume") }

/** Photographs as a Moskva-5 takes them. Null leaves a setting to the meter; focus is the phone's to find as ever. */
@Serializable
data class MoskvaSettings(
    val iris: Double? = null,
    /** Seconds. */
    val time: Double? = null,
    val negative: Negative = Negative.SIX_NINE,
    val film: Emulsion = Emulsion.FOTO_65,
) {
    val byHand get() = iris != null && time != null

    /** Long enough that only many frames together show what moved. */
    val slow get() = time != null && time >= 0.5
}

/** Everything that makes a way of working, as C1 to C3 on a camera's mode dial recall it. */
@Serializable
data class Preset(
    val mode: Mode,
    val lens: String?,
    val format: Format,
    val controls: Controls,
    val look: Look,
    val drive: DriveSettings,
    val film: Film,
    val pattern: Pattern,
    val focusing: AutoFocus,
    val aspect: Aspect,
)

@Serializable
data class Settings(
    val mode: Mode = Mode.PHOTO,
    val lens: String? = null,
    val format: Format = Format.RAW_JPEG,
    val aspect: Aspect = Aspect.FULL,
    /** As they were left, if [keepControls]. */
    val controls: Controls = Controls(),
    val keepControls: Boolean = true,
    val look: Look = Look(),
    val drive: DriveSettings = DriveSettings(),
    val film: Film = Film(),
    val pattern: Pattern = Pattern.EVALUATIVE,
    val focusing: AutoFocus = AutoFocus.CONTINUOUS,
    val tools: Tools = Tools(),
    val presets: List<Preset?> = listOf(null, null, null),
    val moskva: MoskvaSettings = MoskvaSettings(),
    /** Which of the phone's own modes was last used. */
    val phoneMode: Int? = null,

    val directLens: Boolean = true,
    val faces: Boolean = true,
    val stabilise: Boolean = true,
    val flicker: Flicker = Flicker.AUTO,
    val slowestAutoNs: Long? = null,
    val highestAutoIso: Int? = null,
    val angle: Boolean = false,
    val quality: Int = 97,
    val volume: VolumeKeys = VolumeKeys.SHUTTER,
    val sound: Boolean = false,
    val bright: Boolean = false,
    val prefix: String = "AP_",
    val artist: String = "",
    val copyright: String = "",
    val location: Boolean = false,
) {
    val manner get() = Manner(look, pattern, Metering.Caps(slowestAutoNs, highestAutoIso), focusing, faces, stabilise, flicker, quality)

    fun preset() = Preset(mode, lens, format, controls.lasting(), look, drive, film, pattern, focusing, aspect)

    fun with(p: Preset) = copy(
        mode = p.mode, lens = p.lens, format = p.format, controls = p.controls, look = p.look, drive = p.drive, film = p.film,
        pattern = p.pattern, focusing = p.focusing, aspect = p.aspect,
    )
}

class Prefs(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.dataStore)

    val settings: Flow<Settings> = store.data.map { read(it[KEY]) }

    suspend fun current(): Settings = settings.first()

    suspend fun save(settings: Settings) {
        store.edit { it[KEY] = json.encodeToString(Settings.serializer(), settings) }
    }

    private fun read(text: String?): Settings = try {
        if (text == null) Settings() else json.decodeFromString(Settings.serializer(), text)
    } catch (e: SerializationException) {
        Log.w("Prefs", "Settings unreadable; starting again from the defaults", e)
        Settings()
    }

    private companion object {
        val Context.dataStore by preferencesDataStore("settings")
        val KEY = stringPreferencesKey("settings")
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
