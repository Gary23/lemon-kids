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

    @Test
    fun skipsLeadingAndTrailingTapNoiseBeforeVoiceDetection() {
        val leadTap = sineWave(180.0, 100, 18_000) // 100ms 点击开始敲屏声
        val middleSilence = ShortArray(16_000) { 5 } // 1.0s 静音
        val tailTap = sineWave(180.0, 50, 18_000) // 50ms 点击读完敲屏声
        val tapOnly = leadTap + middleSilence + tailTap

        val result = AudioCaptureProcessor.analyzeAndTrimPcm(
            samples = tapOnly,
            skipLeadInMs = 120,
            trimTailMs = 60
        )
        assertFalse("pure tap noise at lead/tail should be filtered out", result.isValidSpeech)
    }

    @Test
    fun speechEndDetectorIgnoresLeadInTapAndTriggersAfterCharacterSilence() {
        val detector = SpeechEndDetector(AutoVadConfig.forTargetType("character", skipLeadInTapNoise = true))
        // 前 120ms（3 帧）强敲屏音不触发开口
        repeat(3) {
            val ev = detector.processFrame(-10.0)
            assertFalse(ev.speechJustDetected)
            assertEquals(null, ev.autoStopReason)
        }
        // 2 帧静音初始化底噪
        repeat(2) { assertEquals(null, detector.processFrame(-55.0).autoStopReason) }
        // 4 帧有效人声（160ms）：第 2 帧触发 speechJustDetected
        assertFalse(detector.processFrame(-18.0).speechJustDetected)
        assertTrue(detector.processFrame(-16.0).speechJustDetected)
        assertFalse(detector.processFrame(-18.0).speechJustDetected)
        assertFalse(detector.processFrame(-20.0).speechJustDetected)
        // 连续静音 16 帧（640ms）尚未到 650ms；第 17 帧（680ms）自动停麦
        var stopped: AutoStopReason? = null
        repeat(16) {
            assertEquals(null, detector.processFrame(-54.0).autoStopReason)
        }
        stopped = detector.processFrame(-54.0).autoStopReason
        assertEquals(AutoStopReason.SPEECH_END, stopped)
    }

    @Test
    fun speechEndDetectorRespectsSentenceLongerPauseAndNoSpeechTimeout() {
        val sentenceDetector = SpeechEndDetector(AutoVadConfig.forTargetType("sentence", skipLeadInTapNoise = false))
        // 无敲屏窗，前 2 帧直接开口
        assertFalse(sentenceDetector.processFrame(-55.0).speechJustDetected)
        assertFalse(sentenceDetector.processFrame(-18.0).speechJustDetected)
        assertTrue(sentenceDetector.processFrame(-18.0).speechJustDetected)
        sentenceDetector.processFrame(-18.0)
        // 800ms 停顿对句子不会提前截断
        repeat(20) {
            assertEquals(null, sentenceDetector.processFrame(-55.0).autoStopReason)
        }
        // 再过 400ms（共 1200ms）触发 SPEECH_END
        var reason: AutoStopReason? = null
        repeat(10) {
            val ev = sentenceDetector.processFrame(-55.0)
            if (ev.autoStopReason != null) reason = ev.autoStopReason
        }
        assertEquals(AutoStopReason.SPEECH_END, reason)

        // 持续 9.2s 未开口不会提前超时，满 10.0s 未开口才触发 NO_SPEECH_TIMEOUT
        val silentDetector = SpeechEndDetector(AutoVadConfig.forTargetType("character", skipLeadInTapNoise = true))
        repeat(230) { // 9200ms < 10000ms
            assertEquals(null, silentDetector.processFrame(-56.0).autoStopReason)
        }
        var timeoutReason: AutoStopReason? = null
        repeat(30) { // 合计 10400ms > 10000ms
            val ev = silentDetector.processFrame(-56.0)
            if (ev.autoStopReason != null) timeoutReason = ev.autoStopReason
        }
        assertEquals(AutoStopReason.NO_SPEECH_TIMEOUT, timeoutReason)

        // 单字在第 6s 开口朗读时，不会被提前截断且能正常触发 SPEECH_END
        val lateSpeaker = SpeechEndDetector(AutoVadConfig.forTargetType("character", skipLeadInTapNoise = true))
        repeat(150) { // 6000ms 静音
            assertEquals(null, lateSpeaker.processFrame(-56.0).autoStopReason)
        }
        assertFalse(lateSpeaker.processFrame(-18.0).speechJustDetected)
        assertTrue(lateSpeaker.processFrame(-16.0).speechJustDetected)
        repeat(4) { assertEquals(null, lateSpeaker.processFrame(-18.0).autoStopReason) }
        var lateStop: AutoStopReason? = null
        repeat(20) {
            val ev = lateSpeaker.processFrame(-56.0)
            if (ev.autoStopReason != null) lateStop = ev.autoStopReason
        }
        assertEquals(AutoStopReason.SPEECH_END, lateStop)
    }
}
