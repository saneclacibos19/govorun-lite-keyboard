package com.govorun.lite.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelTest {
    @Test
    fun silenceAndShortBuffersAreZero() {
        assertEquals(0f, VadRecorder.voiceLevel(ByteArray(0)), 0f)
        assertEquals(0f, VadRecorder.voiceLevel(byteArrayOf(1)), 0f)
        assertEquals(0f, VadRecorder.voiceLevel(ByteArray(1024)), 0f)
    }

    @Test
    fun normalizedLevelFollowsAmplitude() {
        val quiet = VadRecorder.voiceLevel(pcm(amplitude = 20))
        val speech = VadRecorder.voiceLevel(pcm(amplitude = 1000))
        val loud = VadRecorder.voiceLevel(pcm(amplitude = 32767))
        assertEquals(0f, quiet, 0f)
        assertTrue(speech > .4f && speech < .7f)
        assertEquals(1f, loud, 0f)
        assertTrue(loud > speech)
    }

    @Test
    fun negativeAndPositiveSamplesCarryTheSameLevel() {
        val positive = VadRecorder.voiceLevel(pcm(amplitude = 1000))
        val negative = VadRecorder.voiceLevel(pcm(amplitude = -1000))
        assertEquals(positive, negative, 0.0001f)
    }

    private fun pcm(amplitude: Int): ByteArray {
        val samples = 512
        val bytes = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val value = if ((i / 8) % 2 == 0) amplitude else -amplitude
            bytes[i * 2] = (value and 0xff).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        return bytes
    }
}
