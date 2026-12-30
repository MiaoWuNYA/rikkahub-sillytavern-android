package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.LorebookCategory
import me.rerere.rikkahub.data.model.LorebookOrderNode
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertEquals
import org.junit.Test

class LorebookPromptOrderTest {
    private fun entry(name: String, priority: Int = 0) =
        PromptInjection.RegexInjection(name = name, priority = priority)

    @Test fun editorOrderOnlyBreaksPriorityTies() {
        val entries = listOf(entry("A", 100), entry("B", 50), entry("C", 100), entry("D", 200), entry("E", 50))
        val book = Lorebook(entries = entries.reversed(), rootOrder = entries.map { LorebookOrderNode(entryId = it.id) })
        val result = orderOrdinaryLorebookOutput(book.entries.sortedBy { it.priority }, listOf(book))
        assertEquals(listOf("B", "E", "A", "C", "D"), result.map { it.name })
    }

    @Test fun equalPriorityFollowsMixedRootsAndCategoryChildren() {
        val first = LorebookCategory(name = "first")
        val second = LorebookCategory(name = "second")
        val a = entry("A").copy(categoryId = first.id)
        val b = entry("B").copy(categoryId = first.id)
        val c = entry("C")
        val d = entry("D").copy(categoryId = second.id)
        val book = Lorebook(entries = listOf(a, b, c, d), categories = listOf(first, second),
            rootOrder = listOf(LorebookOrderNode(categoryId = second.id), LorebookOrderNode(entryId = c.id),
                LorebookOrderNode(categoryId = first.id)))
        assertEquals(listOf(d, c, a, b), orderOrdinaryLorebookOutput(listOf(b, a, c, d), listOf(book)))
    }

    @Test fun otherBooksAndDestinationsKeepTheirSlots() {
        val a = entry("A")
        val b = entry("B")
        val other = entry("other")
        val depth = entry("depth").copy(position = InjectionPosition.AT_DEPTH, injectDepth = 1)
        val entries = listOf(a, depth, entry("deep").copy(position = InjectionPosition.AT_DEPTH, injectDepth = 3),
            entry("role").copy(position = InjectionPosition.AT_DEPTH, injectDepth = 1, role = MessageRole.ASSISTANT),
            entry("x").copy(position = InjectionPosition.OUTLET, outletName = "x"),
            entry("y").copy(position = InjectionPosition.OUTLET, outletName = "y"), b)
        val book = Lorebook(entries = entries, rootOrder = entries.reversed().map { LorebookOrderNode(entryId = it.id) })
        val input = entries.toMutableList().apply { add(1, other) }
        val expected = input.toMutableList().apply { this[0] = b; this[lastIndex] = a }
        assertEquals(expected, orderOrdinaryLorebookOutput(input, listOf(book, Lorebook(entries = listOf(other)))))
    }

    @Test fun legacyBookKeepsInputOrderWithinTies() {
        val entries = listOf(entry("A"), entry("B"))
        assertEquals(entries, orderOrdinaryLorebookOutput(entries, listOf(Lorebook(entries = entries.reversed()))))
    }
}
