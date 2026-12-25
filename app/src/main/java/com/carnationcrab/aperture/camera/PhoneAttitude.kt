package com.carnationcrab.aperture.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.carnationcrab.aperture.core.Attitude
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** How the phone is held. [roll] is null when it cannot be told: lying flat, or sensors denied by GrapheneOS. */
data class Held(val roll: Float? = null, val quarter: Int = 0, val pitch: Float = 0f)

fun heldFlow(context: Context): Flow<Held> = callbackFlow {
    val manager = context.getSystemService(SensorManager::class.java)
    val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    var quarter = 0
    trySend(Held(null, quarter))
    val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val roll = Attitude.roll(e.values[0], e.values[1], e.values[2])
            quarter = Attitude.quarter(roll, quarter)
            // To a quarter of a degree: finer than the eye, coarser than the sensor's noise.
            trySend(Held(roll?.let { (it * 4).roundToInt() / 4f }, quarter, Attitude.pitch(e.values[0], e.values[1], e.values[2]).roundToInt().toFloat()))
        }

        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
    }
    if (sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
    awaitClose { manager.unregisterListener(listener) }
}.conflate().distinctUntilChanged()
