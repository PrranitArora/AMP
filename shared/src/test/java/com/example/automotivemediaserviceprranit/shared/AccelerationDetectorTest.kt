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
    private class Car(mountDegrees: Double = 35.0) {
        val detector = AccelerationDetector()
        private val random = Random(1)
        private val yaw = Math.toRadians(mountDegrees)
        private var tilt = Math.toRadians(60.0)
        private var now = 10_000L

        /** Seconds during which the engine sound would have been on in the last step. */
        var secondsOn = 0f

        fun standStill(seconds: Float) = move(seconds, 0f, 0f, shake = 0.03f)

        fun drive(seconds: Float, forward: Float = 0f, left: Float = 0f, shake: Float = 0.5f) =
            move(seconds, forward, left, shake)

        private fun move(seconds: Float, forward: Float, left: Float, shake: Float) {
            secondsOn = 0f
            repeat((seconds * 50).toInt()) {
                now += 20
                fun noise() = (random.nextFloat() * 2 - 1) * shake
                detector.onMotion(
                    now,
                    toPhone(forward + noise(), left + noise(), noise() * 2),
                    toPhone(0f, 0f, 9.81f)
                )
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

    /** A car that has pulled away once and is now cruising. */
    private fun cruisingCar(mountDegrees: Double = 35.0) = Car(mountDegrees).apply {
        standStill(3f)
        drive(5f, forward = 2f)
        drive(5f)
    }

    private fun assertRevs(car: Car, atLeast: Float) =
        assertTrue("only on for ${car.secondsOn}s", car.secondsOn >= atLeast)

    private fun assertQuiet(car: Car) = assertEquals(0f, car.secondsOn, 0f)

    @Test fun `revs on the very first pull-away`() {
        val car = Car()
        car.standStill(3f); assertQuiet(car)
        car.drive(4f, forward = 2.5f); assertRevs(car, 2.8f)
    }

    @Test fun `revs when speeding up again while already moving`() {
        val car = cruisingCar()
        car.drive(4f, forward = 2.5f); assertRevs(car, 3.2f)
    }

    @Test fun `stays quiet while just driving along`() {
        val car = cruisingCar()
        car.drive(120f); assertQuiet(car)
        car.drive(30f, shake = 3f); assertQuiet(car)   // rough road
    }

    @Test fun `stops soon after the car stops accelerating`() {
        val car = cruisingCar()
        car.drive(4f, forward = 3f)
        car.drive(5f); assertTrue("on for ${car.secondsOn}s", car.secondsOn < 1.2f)
    }

    @Test fun `stays quiet when braking`() {
        val car = cruisingCar()
        car.drive(3f, forward = -4f); assertQuiet(car)
    }

    @Test fun `stays quiet when cornering`() {
        val car = cruisingCar()
        car.drive(4f, left = 4f); assertQuiet(car)
        car.drive(4f, left = -4f); assertQuiet(car)
    }

    @Test fun `a gentle pull-away is quiet but still shows which way is forward`() {
        val car = Car()
        car.standStill(3f)
        car.drive(8f, forward = 0.9f); assertQuiet(car)
        car.drive(3f, forward = -3f); assertQuiet(car)
        car.drive(3f, forward = 3f); assertRevs(car, 1.8f)
    }

    @Test fun `harder acceleration gives higher intensity`() {
        val gentle = cruisingCar().apply { drive(3f, forward = 1.8f) }
        val hard = cruisingCar().apply { drive(3f, forward = 4f) }
        assertTrue(hard.detector.intensity > gentle.detector.intensity + 0.3f)
    }

    @Test fun `works at any mounting angle`() {
        for (angle in 0..330 step 30) {
            val car = cruisingCar(angle.toDouble())
            car.drive(3f, forward = 3f); assertRevs(car, 2f)
            car.drive(2f)
            car.drive(3f, forward = -3f); assertQuiet(car)
        }
    }

    @Test fun `recovers after backing out of a parking space`() {
        // With a clear stop before driving off, and with only a quick change of gear
        for (pause in listOf(3f, 0.3f)) {
            val car = Car()
            car.standStill(3f)
            car.drive(2f, forward = -1f)
            car.drive(2f, forward = 1f)
            car.standStill(pause)
            car.drive(5f, forward = 2.5f); assertRevs(car, 2f)
            car.drive(3f)
            car.drive(3f, forward = -3f); assertQuiet(car)
        }
    }

    @Test fun `notices a short stop after braking hard`() {
        val car = Car()
        car.drive(5f)
        car.drive(3f, forward = -5f); assertQuiet(car)
        car.standStill(2f)
        car.drive(4f, forward = 2.5f); assertRevs(car, 2.8f)
    }

    @Test fun `stays quiet until it has felt the car pull away`() {
        val car = Car()
        car.drive(10f)
        car.drive(3f, forward = -3f); assertQuiet(car)
        car.drive(5f)
        car.drive(4f, left = 3f); assertQuiet(car)
    }

    @Test fun `stays quiet when the phone is picked up`() {
        val car = Car()
        car.standStill(4f)
        car.tiltPhone(45.0)
        car.drive(3f, forward = 3f); assertQuiet(car)
    }

    @Test fun `learns again after the phone is moved`() {
        val car = cruisingCar()
        car.tiltPhone(45.0)
        car.drive(4f)
        car.drive(3f, forward = -3f); assertQuiet(car)
        car.standStill(3f)
        car.drive(4f, forward = 2.5f); assertRevs(car, 2.8f)
    }
}
