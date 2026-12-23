package com.example.automotivemediaserviceprranit.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Runs simulated drives through [AccelerationDetector]. */
class AccelerationDetectorTest {

    /**
     * A car with a phone mounted at an arbitrary fixed angle.  Forces are given relative
     * to the car and rotated into the phone's axes, as the real sensors would see them.
     */
    private class Car(val gps: Boolean, mountDegrees: Double = 35.0) {
        val detector = AccelerationDetector()
        private val random = Random(1)
        private val yaw = Math.toRadians(mountDegrees)
        private var tilt = Math.toRadians(60.0)
        private var now = 10_000L
        private var speed = 0f

        /** Seconds during which the engine sound would have been on in the last [drive]. */
        var secondsOn = 0f

        fun drive(
            seconds: Int, forward: Float = 0f, left: Float = 0f,
            shake: Float = if (speed > 0.5f || forward != 0f) 0.5f else 0.03f
        ) {
            secondsOn = 0f
            repeat(seconds * 50) {
                now += 20
                speed = maxOf(0f, speed + forward * 0.02f)
                fun noise() = (random.nextFloat() * 2 - 1) * shake
                detector.onMotion(
                    now,
                    toPhone(forward + noise(), left + noise(), noise() * 2),
                    toPhone(0f, 0f, 9.81f)
                )
                if (gps && now % 1_000 == 0L) detector.onSpeed(now, speed)
                if (detector.intensity > 0f) secondsOn += 0.02f
            }
        }

        fun tiltPhone(degrees: Double) { tilt += Math.toRadians(degrees) }

        private fun toPhone(forward: Float, left: Float, up: Float): FloatArray {
            val x = forward * cos(yaw) - left * sin(yaw)
            val y = forward * sin(yaw) + left * cos(yaw)
            return floatArrayOf(
                x.toFloat(),
                (y * cos(tilt) - up * sin(tilt)).toFloat(),
                (y * sin(tilt) + up * cos(tilt)).toFloat()
            )
        }
    }

    /** Normal town driving, enough for GPS to show which way is forward. */
    private fun warmedUpCar() = Car(gps = true).apply {
        drive(3)
        drive(6, forward = 2f)
        drive(5)
        drive(4, forward = -2f)
        drive(5)
    }

    private fun assertRevs(car: Car, atLeast: Float) =
        assertTrue("only on for ${car.secondsOn}s", car.secondsOn >= atLeast)

    private fun assertQuiet(car: Car) = assertEquals(0f, car.secondsOn, 0f)

    @Test fun `revs on the first acceleration using GPS`() {
        val car = Car(gps = true)
        car.drive(3); assertQuiet(car)
        car.drive(6, forward = 2.5f); assertRevs(car, 3f)
    }

    @Test fun `revs promptly once it knows which way is forward`() {
        val car = warmedUpCar()
        car.drive(4, forward = 2.5f); assertRevs(car, 3f)
    }

    @Test fun `stops soon after the car stops accelerating`() {
        val car = warmedUpCar()
        car.drive(4, forward = 3f)
        car.drive(5); assertTrue("on for ${car.secondsOn}s", car.secondsOn < 1.5f)
    }

    @Test fun `stays quiet when braking`() {
        val car = warmedUpCar()
        car.drive(5)
        car.drive(3, forward = -4f); assertQuiet(car)
    }

    @Test fun `stays quiet when cornering`() {
        val car = warmedUpCar()
        car.drive(4, left = 4f); assertQuiet(car)
        car.drive(4, left = -4f); assertQuiet(car)
    }

    @Test fun `stays quiet when cruising on a rough road`() {
        val car = warmedUpCar()
        car.drive(20, shake = 3f); assertQuiet(car)
    }

    @Test fun `stays quiet when pulling away gently`() {
        val car = warmedUpCar()
        car.drive(8, forward = 0.7f); assertQuiet(car)
    }

    @Test fun `harder acceleration gives higher intensity`() {
        val gentle = warmedUpCar().apply { drive(3, forward = 1.8f) }
        val hard = warmedUpCar().apply { drive(3, forward = 4f) }
        assertTrue(hard.detector.intensity > gentle.detector.intensity + 0.3f)
    }

    @Test fun `works at any mounting angle`() {
        for (angle in 0..330 step 30) {
            val car = Car(gps = true, mountDegrees = angle.toDouble())
            car.drive(3); car.drive(6, forward = 2f); car.drive(5)
            car.drive(3, forward = 3f); assertRevs(car, 2f)
            car.drive(2)
            car.drive(3, forward = -3f); assertQuiet(car)
        }
    }

    @Test fun `without GPS it learns forward from pulling away`() {
        val car = Car(gps = false)
        car.drive(4); assertQuiet(car)
        car.drive(4, forward = 2.5f); assertRevs(car, 2f)
        car.drive(5)
        car.drive(3, forward = -3f); assertQuiet(car)
        car.drive(4, left = 3f); assertQuiet(car)
    }

    @Test fun `without GPS it stays quiet when the phone is picked up`() {
        val car = Car(gps = false)
        car.drive(4)
        car.tiltPhone(45.0)
        car.drive(3, forward = 3f); assertQuiet(car)
    }

    @Test fun `forgets which way is forward when the phone is moved`() {
        val car = warmedUpCar()
        car.tiltPhone(45.0)
        car.drive(4)
        // Falls back to GPS speed, so it is still right, only slower
        car.drive(3, forward = -3f); assertQuiet(car)
        car.drive(4)
        car.drive(6, forward = 2.5f); assertRevs(car, 3f)
    }
}
