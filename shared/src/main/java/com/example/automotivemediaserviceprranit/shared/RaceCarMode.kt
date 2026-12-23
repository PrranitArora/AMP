package com.example.automotivemediaserviceprranit.shared

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Race Car Sound feature: watches the phone's accelerometer and reports how hard the car
 * is accelerating.  Uses no location data and needs no permission.
 *
 * Runs inside [MusicService] rather than an activity so that it keeps working with the
 * phone locked or showing Android Auto.
 *
 * All calls and callbacks are on the main thread.
 *
 * @param onAcceleration called when the value changes: 0 when the car is not
 *                       accelerating, otherwise how hard, up to 1.
 */
class RaceCarMode(
    context: Context,
    private val onAcceleration: (Float) -> Unit
) {

    companion object {
        /** App settings file, shared with the phone UI. */
        const val PREF_FILE = "amp_settings"

        /** Whether the engine sound is switched on. */
        const val KEY_ENABLED = "race_car_enabled"

        private const val TAG = "RaceCarMode"

        /** Longest gap between sensor readings before the last one is considered stale. */
        private const val SENSOR_TIMEOUT_MS = 1_000L

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)
    }

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private var detector = AccelerationDetector()
    private val gravity = FloatArray(3)
    private var running = false
    private var lastReported = 0f

    /**
     * Android stops sending sensor readings when the app goes to the background without
     * music playing.  Without this the engine would then keep revving forever.
     */
    private val handler = Handler(Looper.getMainLooper())
    private val sensorTimeout = Runnable { report(0f) }

    /** Starts watching.  Does nothing if already started. */
    fun start() {
        if (running) return
        running = true
        detector = AccelerationDetector()
        // Android derives both of these from the accelerometer: one is the pull of
        // gravity, the other is whatever acceleration is left without it.
        for (type in intArrayOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION)) {
            val sensor = sensorManager.getDefaultSensor(type)
            if (sensor == null) Log.w(TAG, "This device lacks sensor type $type")
            else sensorManager.registerListener(
                sensorListener, sensor, SensorManager.SENSOR_DELAY_GAME
            )
        }
    }

    /** Stops watching and reports 0 if the car was accelerating. */
    fun stop() {
        if (!running) return
        running = false
        sensorManager.unregisterListener(sensorListener)
        report(0f)
    }

    private fun report(value: Float) {
        handler.removeCallbacks(sensorTimeout)
        if (value > 0f) handler.postDelayed(sensorTimeout, SENSOR_TIMEOUT_MS)
        if (value == lastReported) return
        if ((value > 0f) != (lastReported > 0f)) {
            Log.d(TAG, if (value > 0f) "Accelerating" else "No longer accelerating")
        }
        lastReported = value
        onAcceleration(value)
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_GRAVITY) {
                event.values.copyInto(gravity, endIndex = 3)
            } else {
                detector.onMotion(SystemClock.elapsedRealtime(), event.values, gravity)
                report(detector.intensity)
            }
        }
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }
}
