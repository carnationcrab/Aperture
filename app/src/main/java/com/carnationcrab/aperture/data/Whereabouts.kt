package com.carnationcrab.aperture.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper

/** Where the phone is, only while the viewfinder is open and only if asked for. Uses Android's own location, no service. */
class Whereabouts(private val context: Context, private val onPlace: (Location?) -> Unit) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val listener = LocationListener { onPlace(it) }
    private var running = false

    val allowed get() = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // Checked by [allowed].
    fun start() {
        if (running || !allowed) return
        val providers = manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        if (providers.isEmpty()) return
        running = true
        // A place older than this is likely somewhere else.
        val recent = System.currentTimeMillis() - 5 * 60_000
        providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.filter { it.time > recent }.maxByOrNull { it.time }?.let(onPlace)
        for (p in providers) runCatching { manager.requestLocationUpdates(p, 10_000, 10f, listener, Looper.getMainLooper()) }
    }

    fun stop() {
        if (running) manager.removeUpdates(listener)
        running = false
        onPlace(null)
    }
}
