package com.example.automotivemediaserviceprranit

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Monitors the phone's linear-acceleration sensor to compute the current [DriveState].
 * Uses no location data and needs no permission.
 *
 * This is activated only when the user enables the "Power" toggle in Settings.
 * It is designed for the common Android Auto use-case where the phone is mounted
 * in the car: the phone's sensors mirror the car's motion closely enough to give
 * meaningful drive-state feedback.
 *
 * Sensor data
 * ───────────
 * - **Acceleration**: [Sensor.TYPE_LINEAR_ACCELERATION] (excludes gravity).
 *   The instantaneous magnitude is smoothed with a simple exponential filter
 *   to reduce jitter.
 *
 * State machine (acceleration magnitude in m/s²)
 * ──────────────────────────────────────────────
 *   STEADY      accel < [ACCEL_LOW_THRESHOLD]
 *   LOW_ACCEL   accel < [ACCEL_HIGH_THRESHOLD]
 *   HIGH_ACCEL  accel ≥ [ACCEL_HIGH_THRESHOLD]
 *
 * The sensor cannot tell a stopped car from one at a constant speed: both are STEADY.
 */
class DriveStateMonitor(
    context: Context,
    private val onStateChanged: (DriveState) -> Unit
) {

    // ── Drive states ──────────────────────────────────────────────────────────

    enum class DriveState(
        /** Human-readable label shown in the player bar. */
        val label: String,
        /** Colour used to tint the state badge background. */
        val color: Int
    ) {
        /** Stopped, or driving smoothly at a constant speed. */
        STEADY(
            "Steady",
            0xFF9E9E9E.toInt()    // grey
        ),
        /** Small changes in speed or direction. */
        LOW_ACCEL(
            "Coasting",
            0xFF4CAF50.toInt()    // green
        ),
        /** A strong push — pushing it. */
        HIGH_ACCEL(
            "Accelerating",
            0xFFFF9800.toInt()    // orange
        );
    }

    // ── Thresholds ────────────────────────────────────────────────────────────

    companion object {
        /** Acceleration considered "low" (m/s²). Below this → steady. */
        private const val ACCEL_LOW_THRESHOLD  = 0.6f

        /** Acceleration considered "high" (m/s²). At or above this → accelerating state. */
        private const val ACCEL_HIGH_THRESHOLD = 2.0f

        /** Smoothing factor for the exponential acceleration filter (0 = no change, 1 = raw). */
        private const val ACCEL_ALPHA = 0.15f
    }

    // ── Internal state ────────────────────────────────────────────────────────

    private val sensorManager  = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private var smoothedAccel: Float = 0f

    private var lastState: DriveState = DriveState.STEADY

    // ── SensorEventListener ───────────────────────────────────────────────────

    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            // Magnitude of the 3-axis linear acceleration vector
            val raw = sqrt(
                event.values[0] * event.values[0] +
                event.values[1] * event.values[1] +
                event.values[2] * event.values[2]
            )
            // Exponential moving average to smooth jitter
            smoothedAccel = ACCEL_ALPHA * raw + (1f - ACCEL_ALPHA) * smoothedAccel
            updateState()
        }
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Starts listening to the sensor.  Call this on the main thread when the user
     * enables the Power toggle.
     */
    fun start() {
        val linearAccel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        if (linearAccel != null) {
            sensorManager.registerListener(
                accelListener,
                linearAccel,
                SensorManager.SENSOR_DELAY_UI   // ~60 ms sampling, sufficient for car states
            )
        }
    }

    /** Stops listening to the sensor. */
    fun stop() {
        sensorManager.unregisterListener(accelListener)
        smoothedAccel = 0f
        lastState     = DriveState.STEADY
    }

    // ── State machine ─────────────────────────────────────────────────────────

    private fun updateState() {
        val newState = computeState()
        if (newState != lastState) {
            lastState = newState
            onStateChanged(newState)
        }
    }

    private fun computeState(): DriveState = when {
        smoothedAccel >= ACCEL_HIGH_THRESHOLD -> DriveState.HIGH_ACCEL
        smoothedAccel >= ACCEL_LOW_THRESHOLD  -> DriveState.LOW_ACCEL
        else                                  -> DriveState.STEADY
    }
}
