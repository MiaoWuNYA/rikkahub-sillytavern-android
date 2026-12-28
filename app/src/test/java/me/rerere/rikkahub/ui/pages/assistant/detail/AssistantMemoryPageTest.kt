package me.rerere.rikkahub.ui.pages.assistant.detail

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantMemoryPageTest {
    @Test
    fun `rag threshold label follows the dragged local value`() {
        assertEquals("0.00", ragSimilarityThresholdLabel(0f))
        assertEquals("0.20", ragSimilarityThresholdLabel(0.2f))
        assertEquals("0.35", ragSimilarityThresholdLabel(0.35f))
        assertEquals("1.00", ragSimilarityThresholdLabel(1f))
    }

    @Test
    fun `rag limit label follows the dragged local value`() {
        assertEquals("1", ragLimitLabel(1))
        assertEquals("6", ragLimitLabel(6))
        assertEquals("12", ragLimitLabel(12))
        assertEquals("20", ragLimitLabel(20))
    }
}
