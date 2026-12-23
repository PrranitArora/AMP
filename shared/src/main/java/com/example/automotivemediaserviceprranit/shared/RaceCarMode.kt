package com.example.automotivemediaserviceprranit.shared

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Race Car Sound feature: watches the motion sensors and GPS speed, and reports how
 * hard the car is accelerating.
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
    private val context: Context,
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

        fun hasLocationPermission(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private var detector = AccelerationDetector()
    private val gravity = FloatArray(3)
    private var sensorsOn = false
    private var gpsOn = false
    private var lastReported = 0f

    /**
     * Android stops sending sensor readings when the app goes to the background without
     * music playing.  Without this the engine would then keep revving forever.
     */
    private val handler = Handler(Looper.getMainLooper())
    private val sensorTimeout = Runnable { report(0f) }

    /**
     * Starts watching.  Safe to call again: it only adds what is not running yet, such
     * as GPS after the location permission has been granted.
     */
    fun start() {
        if (!sensorsOn) {
            sensorsOn = true
            detector = AccelerationDetector()
            for (type in intArrayOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION)) {
                sensorManager.getDefaultSensor(type)?.let {
                    sensorManager.registerListener(
                        sensorListener, it, SensorManager.SENSOR_DELAY_GAME
                    )
                }
            }
        }
        if (!gpsOn && hasLocationPermission(context)) {
            try {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 1_000L, 0f, locationListener
                )
                gpsOn = true
            } catch (e: SecurityException) {
                Log.w(TAG, "Location permission was revoked", e)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "This device has no GPS", e)
            }
        }
    }

    /** Stops watching and reports 0 if the car was accelerating. */
    fun stop() {
        if (sensorsOn) sensorManager.unregisterListener(sensorListener)
        if (gpsOn) locationManager.removeUpdates(locationListener)
        sensorsOn = false
        gpsOn = false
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

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!location.hasSpeed()) return
            detector.onSpeed(location.elapsedRealtimeNanos / 1_000_000, location.speed)
            report(detector.intensity)
        }
        // These have no default implementation on API 28 and 29
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }
}
