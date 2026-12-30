package me.rerere.rikkahub.data.export

import me.rerere.rikkahub.data.ai.transformers.orderOrdinaryLorebookOutput
import me.rerere.rikkahub.data.model.orderedOrdinaryEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetPromptGroupsTest {
    private val toolkit = """"baibaiToolkit":{"presetPromptGroups":{
        "groups":[{"id":"g","name":"Toolkit","enabled":false}],
        "prompts":{"a":{"groupId":"g"},"b":{"groupId":"g"},"marker":{"groupId":"g"}}
    }}"""
    private val fallback = """"entryGrouping":[{"name":"Fallback","memberIdentifiers":["a","unknown","b"]}]"""

    private fun read(extensions: String = "") = requireNotNull(LorebookSerializer.importOrderedBook(
        """{"prompts":[
            {"identifier":"a","name":"same","content":"A","enabled":false},
            {"identifier":"marker","marker":true},
            {"identifier":"b","name":"same","content":"B","injection_position":0,"injection_depth":7},
            {"identifier":"c","content":"C"},
            {"identifier":"extra","content":"D"}
        ],"prompt_order":[{"character_id":100001,"order":[
            {"identifier":"c"},{"identifier":"b"},{"identifier":"marker"},{"identifier":"a"}
        ]}]$extensions}"""
    ))

    private fun checkGroup(fields: String, name: String) {
        val original = read()
        val book = read(""","extensions":{$fields}""")
        val category = book.categories.single()
        assertEquals(name, category.name)
        assertEquals(listOf(null, category.id, category.id, null), book.entries.map { it.categoryId })
        assertEquals(listOf("C", "B", "A", "D"), book.entries.map { it.content })
        assertEquals(original.entries, book.entries.mapIndexed { index, entry ->
            entry.copy(id = original.entries[index].id, categoryId = null)
        })
        assertEquals(book.entries, book.orderedOrdinaryEntries())
        val active = book.entries.filter { it.enabled }
        assertEquals(active, orderOrdinaryLorebookOutput(active, listOf(book)))
    }

    @Test fun toolkitPreservesPromptOrderAndSettings() = checkGroup(toolkit, "Toolkit")

    @Test fun fallbackResolvesIdentifiersNotDisplayNames() = checkGroup(fallback, "Fallback")

    @Test fun preferToolkitWithoutCombiningGroups() = checkGroup("$fallback,$toolkit", "Toolkit")

    @Test fun malformedToolkitFallsBack() =
        checkGroup(""""baibaiToolkit":{"presetPromptGroups":{"groups":[null]}},$fallback""", "Fallback")

    @Test fun missingOrMalformedExtensionsKeepPlainImport() {
        for (suffix in listOf("", ""","extensions":false""", ""","extensions":{"entryGrouping":[1,{"name":"x","memberIdentifiers":{}}]}""")) {
            val book = read(suffix)
            assertTrue(book.categories.isEmpty() && book.rootOrder.isEmpty())
            assertEquals(listOf("C", "B", "A", "D"), book.entries.map { it.content })
        }
    }

    @Test fun nonContiguousMembersCannotPullLaterPromptsForward() {
        val book = read(""","extensions":{"entryGrouping":[{"name":"split","memberIdentifiers":["c","extra"]}]}""")
        assertEquals(book.entries, book.orderedOrdinaryEntries())
    }
}
