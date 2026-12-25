package com.carnationcrab.aperture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.carnationcrab.aperture.camera.Mode
import com.carnationcrab.aperture.ui.ApertureApp
import com.carnationcrab.aperture.ui.ApertureTheme

/** Set by the viewfinder while keys mean something to it. Returns whether the key was used. */
interface KeyListener {
    var onKey: ((key: Int, down: Boolean) -> Boolean)?
}

open class MainActivity : ComponentActivity(), KeyListener {
    override var onKey: ((Int, Boolean) -> Boolean)? = null

    /** Over a locked phone: only what is taken now may be seen. */
    protected open val locked = false
    private val asked = mutableStateOf<Mode?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        if (savedInstanceState == null) asked.value = modeOf(intent)
        setContent { ApertureTheme { ApertureApp(asked.value, { asked.value = null }, locked, ::brighten) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        asked.value = modeOf(intent)
    }

    private fun modeOf(intent: Intent?): Mode? = when (intent?.action) {
        MediaStore.INTENT_ACTION_VIDEO_CAMERA -> Mode.VIDEO
        MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA, MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE -> Mode.PHOTO
        SCAN -> Mode.SCAN
        else -> null
    }

    private fun brighten(on: Boolean) {
        window.attributes = window.attributes.apply { screenBrightness = if (on) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }

    private fun used(key: Int, down: Boolean): Boolean {
        val listener = onKey ?: return false
        return when (key) {
            // A Bluetooth remote sends volume up; some send the others.
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_HEADSETHOOK -> listener(key, down)
            else -> false
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        if (event.repeatCount > 0 && onKey != null && keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) true
        else if (event.repeatCount > 0 && held) true
        else used(keyCode, true).also { held = it } || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = used(keyCode, false).also { held = false } || super.onKeyUp(keyCode, event)

    private var held = false

    companion object {
        const val SCAN = "com.carnationcrab.aperture.SCAN"
    }
}

/** The camera over a locked phone. It ends with the screen going dark, and with it what it was allowed to show. */
class LockedActivity : MainActivity() {
    override val locked = true

    private val dark = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiver(dark, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        unregisterReceiver(dark)
        super.onDestroy()
    }
}
