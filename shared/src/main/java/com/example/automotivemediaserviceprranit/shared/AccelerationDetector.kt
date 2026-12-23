package com.example.automotivemediaserviceprranit.shared

import kotlin.math.sqrt

/**
 * Decides whether the car is speeding up, and how hard, from the phone's accelerometer.
 *
 * Driving at a steady speed produces no push at all, so cruising is silent.  But the size
 * of the push alone is not enough: braking, cornering and potholes push the phone just as
 * hard as the throttle does.  So this class works out which way "forward" is relative to
 * the phone, and only counts the push in that direction.  The phone can sit in the car at
 * any angle.
 *
 * How forward is found
 * ────────────────────
 * The steady push that follows a standstill is the car pulling away, so it points forward.
 * Each stop adds to what was learned before.  Until the first pull-away the direction is
 * unknown and nothing is reported.
 *
 * Backing out of a parking space teaches it the wrong way round.  That shows up as soon as
 * the car drives off: the push adds up to a large speed backwards, and the axis is flipped.
 *
 * The axis is forgotten when the phone is moved to a different angle.
 *
 * Pure logic with no Android dependencies.  Times are in milliseconds on a monotonic
 * clock.  Not thread-safe: call from a single thread.
 */
class AccelerationDetector {

    /** 0 when the car is not accelerating, otherwise how hard, up to 1. */
    var intensity: Float = 0f
        private set

    // ── Motion ────────────────────────────────────────────────────────────────

    private var lastSampleAt = NEVER
    private val gravityDir = FloatArray(3)
    private val push = FloatArray(3)          // smoothed horizontal acceleration
    private var roughness = 0f                // smoothed square of total acceleration

    // ── Standstill and pulling away ───────────────────────────────────────────

    private var stillSince = NEVER
    private var lastStillAt = NEVER
    private val stillGravityDir = FloatArray(3)   // phone angle when it came to rest
    private var launchSince = NEVER
    private var launchLearned = false
    private val velocity = FloatArray(3)      // push added up since the last standstill

    // ── Forward axis, relative to the phone ───────────────────────────────────

    private var forward: FloatArray? = null
    private val forwardGravityDir = FloatArray(3)
    private val launches = FloatArray(3)      // directions of past launches, fading out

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

        val dt = if (lastSampleAt == NEVER) 0f
                 else ((timeMs - lastSampleAt) / 1000f).coerceIn(0f, MAX_SAMPLE_GAP_S)
        lastSampleAt = timeMs

        // Drop the vertical part, which is mostly bumps in the road
        val vertical = dot(accel, gravityDir)
        val smoothing = dt / (PUSH_SMOOTHING_S + dt)
        for (i in 0..2) {
            val horizontal = accel[i] - vertical * gravityDir[i]
            push[i] += smoothing * (horizontal - push[i])
            velocity[i] += horizontal * dt
        }
        // Capped, so that braking hard does not delay noticing that the car has stopped
        val shake = minOf(dot(accel, accel), MAX_ROUGHNESS * MAX_ROUGHNESS)
        roughness += dt / (ROUGHNESS_SMOOTHING_S + dt) * (shake - roughness)

        if (forward != null && dot(gravityDir, forwardGravityDir) < SAME_ANGLE_COS) {
            forward = null
            launches.fill(0f)
        }
        trackStandstill(timeMs)
        learnFromLaunch(timeMs)
        flipIfBackwards(timeMs)
        evaluate(timeMs)
    }

    // ── Learning which way is forward ─────────────────────────────────────────

    private fun trackStandstill(timeMs: Long) {
        // Someone picked the phone up, so the next push is not the car pulling away
        if (stillSince != NEVER || lastStillAt != NEVER) {
            if (dot(gravityDir, stillGravityDir) < SAME_ANGLE_COS) {
                stillSince = NEVER
                lastStillAt = NEVER
            }
        }

        // Even a smooth road shakes the phone more than an idling engine does
        if (roughness > STILL_ROUGHNESS * STILL_ROUGHNESS) {
            stillSince = NEVER
            return
        }
        if (stillSince == NEVER) {
            stillSince = timeMs
            gravityDir.copyInto(stillGravityDir)
        }
        if (timeMs - stillSince >= STILL_TIME_MS) {
            lastStillAt = timeMs
            velocity.fill(0f)
            launchLearned = false
        }
    }

    private fun learnFromLaunch(timeMs: Long) {
        val pullingAway = !launchLearned &&
            sinceStandstill(timeMs) < LAUNCH_WINDOW_MS &&
            length(push) >= LAUNCH_ACCEL
        if (!pullingAway) {
            launchSince = NEVER
            return
        }
        if (launchSince == NEVER) launchSince = timeMs
        if (timeMs - launchSince >= LAUNCH_TIME_MS) {
            launchLearned = true
            val size = length(push)
            for (i in 0..2) launches[i] = launches[i] * LAUNCH_MEMORY + push[i] / size
            setForward(launches)
        }
    }

    private fun flipIfBackwards(timeMs: Long) {
        val axis = forward ?: return
        // Small sensor errors add up, so the speed is only trusted for a while
        if (sinceStandstill(timeMs) > SPEED_TRUSTED_MS) return
        if (dot(velocity, axis) < BACKWARDS_SPEED) {
            for (i in 0..2) launches[i] = -axis[i]
            setForward(launches)
        }
    }

    private fun setForward(direction: FloatArray) {
        val size = length(direction)
        if (size < 0.01f) return
        forward = FloatArray(3) { direction[it] / size }
        gravityDir.copyInto(forwardGravityDir)
    }

    private fun sinceStandstill(timeMs: Long) =
        if (lastStillAt == NEVER) Long.MAX_VALUE else timeMs - lastStillAt

    // ── Decision ──────────────────────────────────────────────────────────────

    private fun evaluate(timeMs: Long) {
        val accel = forward?.let { dot(push, it) } ?: 0f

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

    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun length(a: FloatArray) = sqrt(dot(a, a))

    private companion object {
        const val NEVER = Long.MIN_VALUE

        // Acceleration, m/s².  A normal pull-away is 1–2; flooring it is 3–5.
        const val START_ACCEL = 1.3f
        const val STOP_ACCEL  = 0.6f
        const val FULL_ACCEL  = 4.0f
        const val START_TIME_MS = 250L
        const val STOP_TIME_MS  = 250L
        const val MIN_INTENSITY = 0.15f

        const val PUSH_SMOOTHING_S      = 0.35f
        const val ROUGHNESS_SMOOTHING_S = 0.5f
        const val MAX_SAMPLE_GAP_S      = 0.2f

        const val STILL_ROUGHNESS  = 0.15f     // m/s², RMS
        const val MAX_ROUGHNESS    = 0.3f
        const val STILL_TIME_MS    = 1_000L
        const val LAUNCH_ACCEL     = 0.6f      // m/s², so gentle pull-aways teach it too
        const val LAUNCH_WINDOW_MS = 4_000L
        const val LAUNCH_TIME_MS   = 400L
        const val LAUNCH_MEMORY    = 0.7f      // weight kept by earlier launches

        const val SPEED_TRUSTED_MS = 30_000L
        const val BACKWARDS_SPEED  = -2f       // m/s

        const val SAME_ANGLE_COS = 0.94f       // about 20°
    }
}
