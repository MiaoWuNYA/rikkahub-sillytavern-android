package me.rerere.asr

import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.asr.providers.RealtimeTranscript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ASRAutoSendDetectorTest {
    private val detector = ASRAutoSendDetector()
    private val quiet = ASRState(status = ASRStatus.Listening, amplitudes = listOf(0f, 0f, 0f))
    private val state = MutableStateFlow(quiet)
    private val stream = RealtimeTranscript(state) {}

    @Test fun `stable preview waits for corrected final even after speech stopped`() {
        stream.started("a")
        stream.preview("a", "半句", append = true)
        assertFalse(detector.sample(state.value, "半句", 0))
        stream.stopped("a")
        assertFalse(detector.sample(state.value, "半句", 5_000))
        stream.completed("a", "完整的一句。")
        assertEquals("完整的一句。", state.value.transcript)
        assertTrue(detector.sample(state.value, state.value.transcript, 5_001))
        assertFalse(detector.sample(state.value, "", 5_002))
    }

    @Test fun `next speech invalidates earlier final until its own stop and completion`() {
        stream.started("a")
        stream.stopped("a")
        stream.started("b")
        stream.preview("b", "再", append = false)
        stream.completed("b", "再见")
        assertFalse(detector.sample(state.value, state.value.transcript, 1_000))
        stream.completed("a", "你好")
        assertTrue(state.value.voiceTurn.isComplete)
        assertFalse(detector.sample(state.value, state.value.transcript, 2_000))
        stream.stopped("b")
        assertEquals("你好 再见", state.value.transcript)
        assertTrue(detector.sample(state.value, "再见", 2_001))
        stream.started("c")
        assertFalse(detector.sample(state.value, "再见", 2_002))
    }

    @Test fun `no VAD events still distinguish delta from a final and discard blank results`() {
        stream.preview("default", "第一", append = true)
        stream.preview("default", "段", append = true)
        assertEquals("第一段", state.value.transcript)
        assertEquals(TranscriptStatus.Pending, state.value.transcriptStatus)
        stream.completed("default", "")
        assertFalse(detector.sample(state.value, state.value.transcript, 2_000))
        stream.completed("default", "确认")
        assertTrue(detector.sample(state.value, state.value.transcript, 2_001))
        assertFalse(detector.sample(state.value.copy(status = ASRStatus.Error), "确认", 2_002))
    }

    @Test fun `stop or commit without a start cannot finalize another item`() {
        stream.stopped("a")
        stream.committed("b")
        stream.completed("b", "第二句")
        assertFalse(detector.sample(state.value, state.value.transcript, 3_000))
        stream.completed("a", "第一句")
        stream.completed("b", "第二句")
        assertEquals("第一句 第二句", state.value.transcript)
        assertTrue(detector.sample(state.value, state.value.transcript, 3_001))
    }

    @Test fun `continuous speech and missing amplitude cannot send stable local text`() {
        val loud = quiet.copy(amplitudes = listOf(0.1f, 0f, 0f))
        repeat(40) { assertFalse(detector.sample(loud, "继续说话", it * 100L)) }
        assertFalse(detector.sample(quiet.copy(amplitudes = emptyList()), "继续说话", 7_000))
        assertFalse(detector.sample(quiet, "继续说话", 7_100))
        assertFalse(detector.sample(quiet, "继续说话", 9_099))
        assertTrue(detector.sample(quiet, "继续说话", 9_100))
    }

    @Test fun `quiet microphone cannot bypass text stability or a reset`() {
        assertFalse(detector.sample(quiet, "上半句", 0))
        assertFalse(detector.sample(quiet, "上下两句", 2_000))
        assertFalse(detector.sample(quiet, "上下两句", 2_799))
        assertTrue(detector.sample(quiet, "上下两句", 2_800))
        detector.reset()
        assertFalse(detector.sample(quiet, "上下两句", 10_000))
    }
}
