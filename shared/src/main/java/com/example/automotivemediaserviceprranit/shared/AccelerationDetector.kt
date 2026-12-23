package com.example.automotivemediaserviceprranit.shared

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Decides whether the car is speeding up, and how hard, from raw phone sensors.
 *
 * The size of the acceleration alone is not enough: braking, cornering and potholes
 * all push the phone just as hard as the throttle does.  So this class works out which
 * way "forward" is relative to the phone, and only counts the push in that direction.
 * The phone can sit in the car at any angle.
 *
 * How forward is found
 * ────────────────────
 * - **With GPS**: when GPS speed rises the phone is being pushed forward, and when it
 *   falls the push is backward.  A few speed changes are enough to fix the axis.
 *   Until then the change in GPS speed is used directly (about a second slower).
 * - **Without GPS**: the first firm push after a standstill is taken as forward,
 *   because that is the car pulling away.  Every new stop corrects it.
 *
 * The axis is forgotten when the phone is moved to a different angle.
 *
 * Pure logic with no Android dependencies.  All times are in milliseconds on one
 * monotonic clock.  Not thread-safe: call from a single thread.
 */
class AccelerationDetector {

    /** 0 when the car is not accelerating, otherwise how hard, up to 1. */
    var intensity: Float = 0f
        private set

    // ── Motion ────────────────────────────────────────────────────────────────

    private var lastMotionAt = NEVER
    private var gravityDir = FloatArray(3)
    private var push = FloatArray(3)          // smoothed horizontal acceleration
    private var roughness = 0f                // smoothed square of total acceleration

    // ── Standstill tracking ───────────────────────────────────────────────────

    private var stillSince = NEVER
    private var lastStillAt = NEVER
    private var stillGravityDir = FloatArray(3)
    private var launchSince = NEVER

    // ── Forward axis, relative to the phone ───────────────────────────────────

    private var forward: FloatArray? = null
    private var forwardGravityDir = FloatArray(3)
    private var gpsEvidence = FloatArray(3)

    // ── GPS speed ─────────────────────────────────────────────────────────────

    private var lastSpeedAt = NEVER
    private var lastSpeed = 0f
    private var gpsAccel = 0f
    private var pushSum = FloatArray(3)       // horizontal push since the last GPS fix
    private var pushTime = 0f

    // ── On/off debouncing ─────────────────────────────────────────────────────

    private var aboveSince = NEVER
    private var belowSince = NEVER

    /**
     * Feeds one motion sample.
     *
     * @param accel   acceleration without gravity, m/s², phone axes
     * @param gravity gravity vector, m/s², phone axes
     */
    fun onMotion(timeMs: Long, accel: FloatArray, gravity: FloatArray) {
        val g = length(gravity)
        if (g < 1f) return   // no usable gravity reading yet
        for (i in 0..2) gravityDir[i] = gravity[i] / g

        val dt = if (lastMotionAt == NEVER) 0f
                 else ((timeMs - lastMotionAt) / 1000f).coerceIn(0f, MAX_SAMPLE_GAP_S)
        lastMotionAt = timeMs

        // Drop the vertical part, which is mostly bumps in the road
        val vertical = dot(accel, gravityDir)
        val smoothing = dt / (PUSH_SMOOTHING_S + dt)
        for (i in 0..2) {
            val horizontal = accel[i] - vertical * gravityDir[i]
            push[i] += smoothing * (horizontal - push[i])
            pushSum[i] += horizontal * dt
        }
        pushTime += dt
        roughness += dt / (ROUGHNESS_SMOOTHING_S + dt) * (dot(accel, accel) - roughness)

        if (forward != null && dot(gravityDir, forwardGravityDir) < SAME_ANGLE_COS) forgetForward()

        trackStandstill(timeMs)
        if (!gpsFresh(timeMs)) learnFromLaunch(timeMs)
        evaluate(timeMs)
    }

    /** Feeds one GPS speed reading.  [timeMs] is when the fix was taken. */
    fun onSpeed(timeMs: Long, speedMps: Float) {
        val dt = (timeMs - lastSpeedAt) / 1000f
        if (lastSpeedAt != NEVER && dt in MIN_FIX_GAP_S..MAX_FIX_GAP_S) {
            val rate = (speedMps - lastSpeed) / dt
            gpsAccel += GPS_SMOOTHING * (rate - gpsAccel)
            if (maxOf(speedMps, lastSpeed) > MIN_LEARNING_SPEED) learnFromGps(rate, dt)
        } else if (lastSpeedAt == NEVER || dt > MAX_FIX_GAP_S) {
            gpsAccel = 0f
        } else {
            return   // fixes too close together to measure a change; wait for the next one
        }
        lastSpeedAt = timeMs
        lastSpeed = speedMps
        pushSum.fill(0f)
        pushTime = 0f
        evaluate(timeMs)
    }

    // ── Learning which way is forward ─────────────────────────────────────────

    private fun learnFromGps(rate: Float, dt: Float) {
        if (abs(rate) < MIN_LEARNING_RATE || pushTime < dt / 2) return
        val mean = FloatArray(3) { pushSum[it] / pushTime }
        if (length(mean) < MIN_LEARNING_PUSH) return

        // Braking has a negative rate and a backward push, so both cases add up forward
        for (i in 0..2) gpsEvidence[i] = gpsEvidence[i] * EVIDENCE_DECAY + mean[i] * rate * dt
        if (length(gpsEvidence) > MIN_EVIDENCE) setForward(gpsEvidence)
    }

    private fun trackStandstill(timeMs: Long) {
        // Even a smooth road shakes the phone more than an idling engine does
        if (roughness > STILL_ROUGHNESS * STILL_ROUGHNESS) {
            stillSince = NEVER
            return
        }
        if (stillSince == NEVER) stillSince = timeMs
        if (timeMs - stillSince >= STILL_TIME_MS) {
            lastStillAt = timeMs
            gravityDir.copyInto(stillGravityDir)
        }
    }

    private fun learnFromLaunch(timeMs: Long) {
        val justLeftStandstill = lastStillAt != NEVER &&
            timeMs - lastStillAt < LAUNCH_WINDOW_MS &&
            dot(gravityDir, stillGravityDir) > SAME_ANGLE_COS   // else someone picked it up
        if (!justLeftStandstill || length(push) < START_ACCEL) {
            launchSince = NEVER
            return
        }
        if (launchSince == NEVER) launchSince = timeMs
        if (timeMs - launchSince >= LAUNCH_TIME_MS) {
            setForward(push)
            lastStillAt = NEVER   // one lesson per stop
        }
    }

    private fun setForward(direction: FloatArray) {
        val size = length(direction)
        forward = FloatArray(3) { direction[it] / size }
        gravityDir.copyInto(forwardGravityDir)
    }

    private fun forgetForward() {
        forward = null
        gpsEvidence.fill(0f)
    }

    // ── Decision ──────────────────────────────────────────────────────────────

    private fun evaluate(timeMs: Long) {
        val accel = forwardAccel(timeMs)

        if (accel >= START_ACCEL) {
            if (aboveSince == NEVER) aboveSince = timeMs
        } else aboveSince = NEVER

        if (accel < STOP_ACCEL) {
            if (belowSince == NEVER) belowSince = timeMs
        } else belowSince = NEVER

        val running = intensity > 0f
        val start = aboveSince != NEVER && timeMs - aboveSince >= START_TIME_MS
        val stop  = belowSince != NEVER && timeMs - belowSince >= STOP_TIME_MS

        intensity = when {
            stop             -> 0f
            running || start -> ((accel - STOP_ACCEL) / (FULL_ACCEL - STOP_ACCEL))
                                    .coerceIn(MIN_INTENSITY, 1f)
            else             -> 0f
        }
    }

    private fun forwardAccel(timeMs: Long): Float {
        val fresh = gpsFresh(timeMs)
        val axis = forward ?: return if (fresh) gpsAccel else 0f
        if (fresh && gpsAccel < GPS_BRAKING) return 0f   // GPS has the last word on braking
        return dot(push, axis)
    }

    private fun gpsFresh(timeMs: Long) =
        lastSpeedAt != NEVER && timeMs - lastSpeedAt < GPS_FRESH_MS

    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun length(a: FloatArray) = sqrt(dot(a, a))

    private companion object {
        const val NEVER = Long.MIN_VALUE

        // Acceleration, m/s².  A normal pull-away is 1–2; flooring it is 3–5.
        const val START_ACCEL = 1.3f
        const val STOP_ACCEL  = 0.6f
        const val FULL_ACCEL  = 4.0f
        const val GPS_BRAKING = -0.7f
        const val START_TIME_MS = 250L
        const val STOP_TIME_MS  = 400L
        const val MIN_INTENSITY = 0.15f

        const val PUSH_SMOOTHING_S      = 0.35f
        const val ROUGHNESS_SMOOTHING_S = 0.5f
        const val MAX_SAMPLE_GAP_S      = 0.2f

        const val STILL_ROUGHNESS  = 0.15f   // m/s², RMS
        const val STILL_TIME_MS    = 1_000L
        const val LAUNCH_WINDOW_MS = 3_000L
        const val LAUNCH_TIME_MS   = 400L

        const val GPS_SMOOTHING      = 0.7f    // share given to the newest reading
        const val GPS_FRESH_MS       = 3_000L
        const val MIN_FIX_GAP_S      = 0.5f
        const val MAX_FIX_GAP_S      = 3f
        const val MIN_LEARNING_SPEED = 3f      // m/s, faster than walking
        const val MIN_LEARNING_RATE  = 0.5f    // m/s²
        const val MIN_LEARNING_PUSH  = 0.3f    // m/s²
        const val EVIDENCE_DECAY     = 0.95f
        const val MIN_EVIDENCE       = 1.5f

        const val SAME_ANGLE_COS = 0.94f       // about 20°
    }
}
