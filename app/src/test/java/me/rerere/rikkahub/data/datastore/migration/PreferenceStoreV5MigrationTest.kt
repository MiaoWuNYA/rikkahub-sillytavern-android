package me.rerere.rikkahub.data.datastore.migration

import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class PreferenceStoreV5MigrationTest {
    private fun characterBook() = Lorebook(
        name = "Source",
        isCharacterBook = true,
        entries = listOf(PromptInjection.RegexInjection(name = "Entry", content = "original", enabled = true, keywords = listOf("key"))),
    )

    private fun edited(book: Lorebook) = book.copy(
        name = "Renamed",
        entries = listOf(book.entries.single().copy(content = "edited", enabled = true, priority = 71)),
    )

    @Test
    fun `backup applies V6 once and preserves customized group chats`() {
        val legacy = """{"activationStrategy":"NATURAL","generationMode":"APPEND","autoModeDelay":5,"autoChatRounds":5}"""
        val customized = legacy.replace("\"autoModeDelay\":5", "\"autoModeDelay\":9")
        val migrated = SettingsJsonMigrator.migrate("""{"groupChats":[$legacy,$customized]}""")
        val groups = JsonInstant.parseToJsonElement(migrated).jsonObject.getValue("groupChats").jsonArray
        val expected = """{"activationStrategy":"LIST","generationMode":"SWAP","autoModeDelay":0,"autoChatRounds":5}"""
        assertEquals(JsonInstant.parseToJsonElement(expected), groups[0])
        assertEquals(JsonInstant.parseToJsonElement(customized), groups[1])
        assertEquals(migrated, SettingsJsonMigrator.migrate(migrated))
    }

    @Test
    fun `V4 disk upgrade preserves even unbound character books and still converts quota`() = runBlocking {
        val book = edited(characterBook())
        val assistant = Assistant(name = "Synthetic", lorebookIds = setOf(book.id))
        val disk = mutablePreferencesOf(
            SettingsStore.VERSION to 4,
            SettingsStore.LOREBOOKS to JsonInstant.encodeToString(listOf(book, book.copy(id = Uuid.random()))),
            SettingsStore.ASSISTANTS to JsonInstant.encodeToString(listOf(assistant)),
            SettingsStore.PROVIDERS to """[{"type":"openai","balanceOption":{"enabled":true}}]""",
        )
        val migration = PreferenceStoreV5Migration()
        assertTrue(migration.shouldMigrate(disk))
        val migrated = migration.migrate(disk)
        assertEquals(disk[SettingsStore.LOREBOOKS], migrated[SettingsStore.LOREBOOKS])
        assertEquals(disk[SettingsStore.ASSISTANTS], migrated[SettingsStore.ASSISTANTS])
        assertTrue("quotaQuery" in migrated[SettingsStore.PROVIDERS].orEmpty())
        assertEquals(5, migrated[SettingsStore.VERSION])
        assertFalse(migration.shouldMigrate(migrated))
    }

    @Test
    fun `settings json migration preserves character books and lorebook bindings`() {
        val book = edited(characterBook())
        val assistant = Assistant(name = "Synthetic", lorebookIds = setOf(book.id))
        val json = """{
            "${SettingsJsonMigrator.VERSION_KEY}": 4,
            "lorebooks": ${JsonInstant.encodeToString(listOf(book))},
            "assistants": ${JsonInstant.encodeToString(listOf(assistant))}
        }"""
        val migrated = SettingsJsonMigrator.migrate(json)
        val root = JsonInstant.parseToJsonElement(migrated).jsonObject
        val restoredBooks = JsonInstant.decodeFromString<List<Lorebook>>(root.getValue("lorebooks").toString())
        val restoredAssistants = JsonInstant.decodeFromString<List<Assistant>>(root.getValue("assistants").toString())
        assertEquals(listOf(book), restoredBooks)
        assertEquals(setOf(book.id), restoredAssistants.single().lorebookIds)
        assertEquals(SettingsJsonMigrator.CURRENT_VERSION, root.getValue(SettingsJsonMigrator.VERSION_KEY).jsonPrimitive.content.toInt())
        assertEquals(migrated, SettingsJsonMigrator.migrate(migrated))
    }
}
