package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.rikkahub.data.model.PromptInjection.ModeInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ModeInjectionSearchTest {
    private val first = ModeInjection(name = "同名", presetGroup = "Alpha")
    private val middle = ModeInjection(name = "同名", content = "前言\n" + "文".repeat(4096) + "NeEdLe")
    private val last = ModeInjection(name = "Needle", presetGroup = "Alpha", enabled = false)
    private val all = listOf(first, middle, last)

    @Test
    fun searchesFullContentTitleAndGroupInSourceOrder() {
        val matches = all.searchModeInjections("  needle ")
        assertEquals(listOf(middle, last), matches)
        assertSame(middle, matches.first())
        assertEquals(listOf(first, last), all.searchModeInjections("ALPHA"))
        assertEquals(listOf(first, middle), all.searchModeInjections("同名"))
        assertEquals(emptyList<ModeInjection>(), all.searchModeInjections(".*"))
        assertSame(all, all.searchModeInjections(""))
        assertSame(all, all.searchModeInjections("  "))
    }

    @Test
    fun bulkActionsUseOriginalIdsAndKeepHiddenRows() {
        val current = listOf(last, first, middle.copy(name = "改名"))
        assertEquals(
            listOf(last, first, middle.copy(name = "改名", enabled = false)),
            current.setModesEnabled(all.searchModeInjections("needle"), false),
        )
    }

    @Test
    fun draggingRequiresClearedSearchAndExistingKeys() {
        assertNull(all.moveModeInjection("Alpha", first.id, last.id))
        assertNull(all.moveModeInjection("", first.id, ModeInjection().id))
        assertEquals(listOf(middle, last, first), all.moveModeInjection("", first.id, last.id))
        assertEquals(listOf(last, first, middle), all.moveModeInjection(" ", last.id, first.id))
    }
}
