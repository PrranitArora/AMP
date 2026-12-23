package com.example.automotivemediaserviceprranit.shared

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.concurrent.thread

/**
 * Plays [EngineSynth] through the media stream, so it reaches the car speakers over
 * Android Auto or Bluetooth the same way music does.
 */
class RaceCarSound {

    private val lock = Any()
    private var playing = false
    @Volatile private var throttle = 0f

    /**
     * Sets how hard the engine is working, from 0 to 1.  Any value above 0 starts the
     * sound; 0 lets the engine wind down and fade out.
     */
    fun setThrottle(value: Float) = synchronized(lock) {
        throttle = value
        if (value > 0f && !playing) {
            playing = true
            thread(name = "RaceCarSound", priority = Thread.MAX_PRIORITY) { play() }
        }
    }

    private fun play() {
        var track: AudioTrack? = null
        try {
            track = createTrack()
            val synth = EngineSynth(SAMPLE_RATE)
            val chunk = ShortArray(SAMPLE_RATE / 50)   // 20 ms
            track.play()
            while (true) {
                synth.render(chunk, throttle)
                if (track.write(chunk, 0, chunk.size) < 0) break
                synchronized(lock) {
                    if (throttle == 0f && synth.isSilent) {
                        playing = false
                        return
                    }
                }
            }
            Log.w(TAG, "Audio output was lost")
        } catch (e: RuntimeException) {
            // No audio output available; music playback must carry on regardless
            Log.w(TAG, "Could not play the engine sound", e)
        } finally {
            track?.release()
        }
        synchronized(lock) { playing = false }
    }

    private fun createTrack(): AudioTrack {
        val minBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(minBytes * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private companion object {
        const val TAG = "RaceCarSound"
        const val SAMPLE_RATE = 48_000
    }
}
