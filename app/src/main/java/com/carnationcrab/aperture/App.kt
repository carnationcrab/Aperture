package com.carnationcrab.aperture

import android.app.Application
import android.content.Context
import com.carnationcrab.aperture.data.Prefs
import com.carnationcrab.aperture.data.Roll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    /** For work that must outlive the screen it began on: a picture being saved above all. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val prefs by lazy { Prefs(this) }
    val roll by lazy { Roll(this) }
}

val Context.app: App get() = applicationContext as App
