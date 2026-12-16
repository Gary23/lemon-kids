package com.lemonkids.kidliteracy.feature.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioCaptureProcessorTest {
    private fun sineWave(freqHz: Double, durationMs: Int, amplitude: Int, sampleRate: Int = 16_000): ShortArray {
        val count = sampleRate * durationMs / 1000
        return ShortArray(count) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toInt().toShort()
        }
    }

    @Test
    fun rejectsLowEnergySilenceWithoutGeneratingWav() {
        val quiet = ShortArray(16_000) { 10 }
        val result = AudioCaptureProcessor.analyzeAndTrimPcm(quiet)
        assertFalse(result.isValidSpeech)
        assertEquals(0, result.wavBytes.size)
        assertEquals(1000, result.durationMs)
    }

    @Test
    fun trimsLeadingAndTrailingSilenceWithPaddingAndValidWavHeader() {
        val leadSilence = ShortArray(16_000) { 5 } // 1.0s
        val speech = sineWave(440.0, 400, 12_000) // 0.4s
        val tailSilence = ShortArray(16_000) { 5 } // 1.0s
        val full = leadSilence + speech + tailSilence

        val result = AudioCaptureProcessor.analyzeAndTrimPcm(full, trimPadMs = 180)
        assertTrue(result.isValidSpeech)
        assertEquals(2400, result.durationMs)
        assertTrue("expected trimmed < 1000ms, got ${result.trimmedDurationMs}", result.trimmedDurationMs in 650..950)
        assertTrue(result.wavBytes.size > 44)
        assertEquals("RIFF", String(result.wavBytes.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(result.wavBytes.copyOfRange(8, 12), Charsets.US_ASCII))
    }

    @Test
    fun computesNormalizedAmplitudeInUnitRange() {
        val silentAmp = AudioCaptureProcessor.computeNormalizedAmplitude(ShortArray(640) { 2 })
        val loudAmp = AudioCaptureProcessor.computeNormalizedAmplitude(sineWave(400.0, 40, 16_000))
        assertEquals(0f, silentAmp, 0.01f)
        assertTrue("expected loudAmp > 0.7f, got $loudAmp", loudAmp > 0.7f)
        assertTrue(loudAmp <= 1f)
    }
}
