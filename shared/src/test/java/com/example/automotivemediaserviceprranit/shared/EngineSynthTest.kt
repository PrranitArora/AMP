package com.example.automotivemediaserviceprranit.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

class EngineSynthTest {

    private val rate = 48_000
    private val synth = EngineSynth(rate)

    private fun render(seconds: Float, throttle: Float) =
        ShortArray((seconds * rate).toInt()).also { synth.render(it, throttle) }

    private fun loudness(samples: ShortArray) =
        sqrt(samples.sumOf { (it / 32768.0) * (it / 32768.0) } / samples.size)

    @Test fun `is silent until the throttle opens`() {
        assertTrue(synth.isSilent)
        assertEquals(0.0, loudness(render(0.5f, 0f)), 0.001)
    }

    @Test fun `is loud under throttle without clipping`() {
        val sound = render(4f, 1f)
        assertTrue("loudness ${loudness(sound)}", loudness(sound) > 0.15)
        assertTrue(sound.maxOf { abs(it.toInt()) } < 32_000)
    }

    @Test fun `fades out completely after lifting off`() {
        render(2f, 1f)
        assertFalse(synth.isSilent)
        render(3f, 0f)
        assertTrue(synth.isSilent)
    }

    /** Leaves a recording in shared/build/ so the sound can be checked by ear. */
    @Test fun `writes a preview`() {
        val sound = render(6f, 0.9f) + render(1.5f, 0f) + render(4f, 0.35f) + render(2f, 0f)
        val wav = ByteBuffer.allocate(44 + sound.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + sound.size * 2).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
        wav.putShort(2).putShort(16).put("data".toByteArray()).putInt(sound.size * 2)
        sound.forEach { wav.putShort(it) }
        File("build").mkdirs()
        File("build/race-car-preview.wav").writeBytes(wav.array())
    }
}
