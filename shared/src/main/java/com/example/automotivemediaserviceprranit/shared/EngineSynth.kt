package com.example.automotivemediaserviceprranit.shared

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Synthesises a V10 race-car engine as 16-bit mono audio.
 *
 * Generating the sound, rather than looping a recording, lets the revs climb and the
 * gears change for exactly as long as the car keeps accelerating.
 *
 * Each cylinder firing is a short pressure pulse.  The cylinders differ slightly, which
 * gives the growl under the main note.  The pulses then ring through three exhaust
 * resonances and are overdriven.
 */
class EngineSynth(private val sampleRate: Int) {

    private var rpm = LAUNCH_RPM
    private var gear = 1
    private var shiftLeft = 0f       // seconds left in the current gear change
    private var level = 0f

    private var cycle = 0.0          // position in the two-turn engine cycle, 0..1
    private var lastInput = 0f
    private var lastOutput = 0f
    private val random = Random(7)
    private val exhaust = arrayOf(
        Resonator(420f, 2.2f, 1.0f),
        Resonator(1_150f, 2.8f, 0.8f),
        Resonator(2_700f, 3.0f, 0.45f)
    )

    /** True once the engine has faded out completely. */
    val isSilent: Boolean get() = level < 0.001f

    /** Fills [out] with the next stretch of sound.  [throttle] is 0 (lift off) to 1. */
    fun render(out: ShortArray, throttle: Float) {
        var pos = 0
        val step = sampleRate / CONTROL_HZ
        while (pos < out.size) {
            val end = minOf(pos + step, out.size)
            val startRpm = rpm
            val startLevel = level
            advanceEngine(throttle, (end - pos).toFloat() / sampleRate)
            for (i in pos until end) {
                val t = (i - pos).toFloat() / (end - pos)
                out[i] = sample(
                    startRpm + (rpm - startRpm) * t,
                    startLevel + (level - startLevel) * t,
                    throttle
                )
            }
            pos = end
        }
    }

    // ── Engine and gearbox ────────────────────────────────────────────────────

    private fun advanceEngine(throttle: Float, dt: Float) {
        if (isSilent && throttle > 0f) {   // fresh launch
            rpm = LAUNCH_RPM
            gear = 1
            shiftLeft = 0f
        }

        val targetLevel: Float
        if (throttle > 0f) {
            if (shiftLeft > 0f) {
                // Drop to the next gear's revs with the power cut
                shiftLeft -= dt
                rpm -= SHIFT_RPM_DROP * dt / SHIFT_S
                targetLevel = 0.35f
            } else {
                val climb = (2_500f + 6_000f * throttle) / (1f + 0.45f * (gear - 1))
                rpm += climb * dt
                targetLevel = 0.6f + 0.4f * throttle
                if (rpm >= REDLINE_RPM) {
                    if (gear < TOP_GEAR) { gear++; shiftLeft = SHIFT_S }
                    else rpm = REDLINE_RPM - random.nextFloat() * 250f   // on the limiter
                }
            }
        } else {
            shiftLeft = 0f
            rpm = maxOf(IDLE_RPM, rpm - 7_000f * dt)
            targetLevel = 0f
        }

        val speed = when {
            shiftLeft > 0f         -> 0.012f
            targetLevel < level    -> 0.18f
            else                   -> 0.04f
        }
        level += (targetLevel - level) * (1f - exp(-dt / speed))
    }

    // ── Sound ─────────────────────────────────────────────────────────────────

    private fun sample(rpm: Float, level: Float, throttle: Float): Short {
        cycle += rpm / 120.0 / sampleRate
        if (cycle >= 1.0) cycle -= 1.0
        val firing = cycle * CYLINDERS
        val cylinder = firing.toInt().coerceAtMost(CYLINDERS - 1)
        val x = (firing - cylinder).toFloat() * PULSE_SHARPNESS

        val pulse = x * exp(1f - x) * CYLINDER_STRENGTH[cylinder]
        val hiss = (random.nextFloat() * 2f - 1f) * (0.05f + 0.22f * pulse)
        val raw = pulse + hiss

        // Remove the constant offset the one-sided pulses leave behind
        val centred = raw - lastInput + 0.995f * lastOutput
        lastInput = raw
        lastOutput = centred

        var sum = 0.35f * centred
        for (r in exhaust) sum += r.process(centred)
        val driven = tanh(sum * (1.3f + 1.2f * throttle))
        return (driven * level * PEAK * Short.MAX_VALUE).toInt().toShort()
    }

    /** Band-pass filter (RBJ cookbook, constant peak gain). */
    private inner class Resonator(frequency: Float, q: Float, private val gain: Float) {
        private val w = 2.0 * PI * frequency / sampleRate
        private val alpha = sin(w) / (2.0 * q)
        private val b0 = (alpha / (1 + alpha)).toFloat()
        private val a1 = (-2 * cos(w) / (1 + alpha)).toFloat()
        private val a2 = ((1 - alpha) / (1 + alpha)).toFloat()
        private var x1 = 0f; private var x2 = 0f
        private var y1 = 0f; private var y2 = 0f

        fun process(x: Float): Float {
            val y = b0 * (x - x2) - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y * gain
        }
    }

    private companion object {
        const val CONTROL_HZ = 200
        const val CYLINDERS = 10
        val CYLINDER_STRENGTH =
            floatArrayOf(1.0f, 0.82f, 0.94f, 0.76f, 1.05f, 0.88f, 0.8f, 1.02f, 0.78f, 0.92f)

        const val IDLE_RPM       = 4_000f
        const val LAUNCH_RPM     = 5_000f
        const val REDLINE_RPM    = 13_500f
        const val SHIFT_RPM_DROP = 3_800f
        const val SHIFT_S        = 0.07f
        const val TOP_GEAR       = 6

        const val PULSE_SHARPNESS = 9f
        const val PEAK = 0.85f
    }
}
