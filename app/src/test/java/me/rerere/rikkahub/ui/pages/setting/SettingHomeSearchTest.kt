package me.rerere.rikkahub.ui.pages.setting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingHomeSearchTest {
    private fun search(query: String) = searchHomeSettings(query) {
        if (it == HomeSetting.Theme.title) "Apparence" else ""
    }

    @Test
    fun matchesLocalizedTitleAndKeywords() {
        assertEquals(setOf(HomeSetting.Theme), search("  APPARENCE "))
        assertEquals(setOf(HomeSetting.Providers), search("Api Key"))
        assertEquals(setOf(HomeSetting.Tavern), search("世界书"))
        assertEquals(setOf(HomeSetting.Backup), search("恢复"))
        assertTrue(search("不存在的设置").isEmpty())
    }

    @Test
    fun streamingTermsShowOneShortcut() {
        for (term in listOf("非流式", "流式", "非流式输出", "流式输出", "STREAM", "non-streaming")) {
            assertEquals(term, setOf(HomeSetting.Stream), search(term))
        }
    }

    @Test
    fun clearedSearchRestoresMenuInOrderWithoutResolvingTitles() {
        for (query in listOf("", "  \t")) {
            val menu = searchHomeSettings(query) { error("No title lookup for an empty search") }
            assertEquals(HomeSetting.entries - HomeSetting.Stream, menu.toList())
        }
    }
}
