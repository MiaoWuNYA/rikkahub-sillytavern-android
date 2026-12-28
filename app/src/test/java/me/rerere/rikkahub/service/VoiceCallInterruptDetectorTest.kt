package me.rerere.rikkahub.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallInterruptDetectorTest {
    @Test
    fun emptyTranscriptWithHighNoiseNeverInterrupts() {
        val detector = VoiceInterruptDetector()
        repeat(20) {
            assertFalse(detector.onSample(transcript = "", averageAmplitude = 0.9f))
        }
    }

    @Test
    fun growingTranscriptWithSuitableAmplitudeInterrupts() {
        val detector = VoiceInterruptDetector()
        assertFalse(detector.onSample(transcript = "停", averageAmplitude = 0.45f))
        assertTrue(detector.onSample(transcript = "停下", averageAmplitude = 0.45f))
    }

    @Test
    fun longStreamingPartialInterruptsWithoutWaitingForFinalAsr() {
        val detector = VoiceInterruptDetector()
        assertTrue(detector.onSample(transcript = "请停下来", averageAmplitude = 0.45f))
    }

    @Test
    fun shortTransientNoiseDoesNotInterrupt() {
        val detector = VoiceInterruptDetector()
        assertFalse(detector.onSample(transcript = "你好", averageAmplitude = 0.9f))
        assertFalse(detector.onSample(transcript = "", averageAmplitude = 0.9f))
        assertFalse(detector.onSample(transcript = "嗯", averageAmplitude = 0.9f))
    }

    @Test
    fun repeatedTwoCharTranscriptInterruptsOnNextSamplingTick() {
        val detector = VoiceInterruptDetector()
        assertFalse(detector.onSample(transcript = "你好", averageAmplitude = 0.45f))
        assertTrue(detector.onSample(transcript = "你好", averageAmplitude = 0.45f))
    }

    @Test
    fun constantAmbientNoiseAt018DoesNotPassAmplitudeGate() {
        val detector = VoiceInterruptDetector()
        assertFalse(detector.onSample(transcript = "停", averageAmplitude = 0.18f))
        assertFalse(detector.onSample(transcript = "停下", averageAmplitude = 0.18f))
        assertFalse(detector.onSample(transcript = "请停下来", averageAmplitude = 0.18f))
    }

    @Test
    fun existingBaselineTranscriptIsNotCountedAsNewSpeech() {
        val detector = VoiceInterruptDetector(baselineTranscript = "上一句")
        assertFalse(detector.onSample(transcript = "上一句", averageAmplitude = 0.9f))
        assertFalse(detector.onSample(transcript = "上一句啊", averageAmplitude = 0.9f))
        assertTrue(detector.onSample(transcript = "上一句请停下", averageAmplitude = 0.45f))
    }
}
