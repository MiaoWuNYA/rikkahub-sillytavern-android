package me.rerere.rikkahub.ui.pages.extensions

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection.ModeInjection
import me.rerere.rikkahub.data.model.PromptInjection.RegexInjection
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.data.model.TavernEmbeddedBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptSearchTest {
    private val entry = RegexInjection(
        name = "灯塔",
        group = "港口",
        keywords = listOf("灯塔", "灯光"),
        secondaryKeys = listOf("海雾"),
        content = "海岸线 NeEdLe",
    )
    private val book = Lorebook(name = "地图", description = "航线", enabled = false, entries = listOf(entry))
    private val mode = ModeInjection(name = "语气", content = "needle", presetGroup = "对话模板", enabled = false)
    private val inline = TavernBookEntry(
        id = 0,
        comment = "塔楼",
        keys = listOf("/a{1,2}/", "潮汐"),
        secondaryKeys = listOf("星图"),
        group = "群岛",
        content = "NEEDLE",
        disable = true,
        extensionsRaw = "{\"custom\":true}",
    )
    private val embedded = TavernEmbeddedBook(name = "手册", description = "水文", entries = listOf(inline))
    private val assistant = Assistant(name = "船长", tavernData = TavernCharacterData(name = "航海家", embeddedBook = embedded))
    private val settings = Settings(lorebooks = listOf(book), assistants = listOf(assistant), modeInjections = listOf(mode))

    private fun withPresets(vararg presets: Pair<String, JsonElement>) = settings.copy(
        huadengSettings = settings.huadengSettings.copy(tavernPresets = mapOf(*presets)),
    )

    @Test
    fun rawPresetKeyTitleAndPromptHitsOpenTheCorrectReadOnlyContent() = runBlocking {
        val text = "潮".repeat(5_000) + "🌊RawBody"
        val preset = Json.parseToJsonElement(
            """{
                "name":"航海预设",
                "prompts":[
                    {"name":"同名","content":"first"},
                    {"name":"同名","content":"$text","enabled":false}
                ],
                "prompts_unused":[{"name":"备选段落","content":"备用正文"}]
            }""",
        )
        val library = withPresets("原始文件" to preset)
        val heading = library.searchPrompts("原始文件").single()
        assertEquals(heading.target, library.searchPrompts("航海预设").single().target)
        assertNull((heading.target as PromptTarget.RawPreset).index)
        assertEquals(2, library.searchPrompts("同名").size)
        val hit = library.searchPrompts(" rawbody ", PromptSource.PRESET).single()
        val target = hit.target as PromptTarget.RawPreset
        assertEquals("原始文件 › 航海预设", hit.path)
        assertEquals(PromptField.CONTENT, hit.match.field)
        assertFalse(hit.enabled)
        assertEquals(1, requireNotNull(target.index))
        assertEquals("RawBody", target.prompts[requireNotNull(target.index)].content.substring(hit.match.range))
        assertEquals("RawBody", hit.match.snippet.substring(hit.match.highlight))
        assertFalse(library.searchPrompts("备用正文").single().enabled)
        assertEquals(PromptField.NAME, library.searchPrompts("备选段落").single().match.field)
        assertTrue(library.searchPrompts("rawbody", PromptSource.LOREBOOK).isEmpty())
        assertTrue(library.searchPrompts("rawbody", PromptSource.EMBEDDED).isEmpty())
    }

    @Test
    fun encodedLegacyPresetsSearchOnlyStringPromptFieldsAndIgnoreMalformedRecords() = runBlocking {
        val library = withPresets(
            "损坏" to JsonPrimitive("{broken: private-value"),
            "旧版" to JsonPrimitive(
                """{
                    "main_prompt":"主提示词", "nsfw_prompt":"旧版备用", "jailbreak_prompt":"末尾提示词",
                    "api_key":"private-value", "settings":{"name":"private-value"},
                    "extensions":{"prompts":[{"content":"private-value"}]},
                    "prompts":[null,42,"private-value",{"name":true,"content":{"api_key":"private-value"}},
                        {"marker":true,"name":"private-value"},
                        {"name":"有效条目","content":"有效正文","identifier":"private-value","token":"private-value"}]
                }""",
            ),
        )
        assertTrue(library.searchPrompts("private-value").isEmpty())
        assertTrue(library.searchPrompts("api_key").isEmpty())
        val target = library.searchPrompts("有效正文").single().target as PromptTarget.RawPreset
        assertEquals(listOf("有效正文", "主提示词", "旧版备用", "末尾提示词"), target.prompts.map { it.content })
        assertFalse(target.toString().contains("private-value"))
        assertEquals(2, library.searchPrompts("提示词").size)
        assertFalse(library.searchPrompts("旧版备用").single().enabled)
    }

    @Test
    fun rawDeduplicationIsPerGroupAndRetainsUnmaterializedEntries() = runBlocking {
        val raw = Json.parseToJsonElement(
            """{"prompts":[
                {"name":"语气","content":"needle"},
                {"name":"航速","content":"全速前进"},
                {"name":"路线","content":"绕开暗礁"}
            ]}""",
        )
        val imported = ModeInjection(name = "航速", content = "全速前进", presetGroup = mode.presetGroup)
        val library = withPresets("对话模板" to raw).copy(modeInjections = listOf(mode, imported))
        assertEquals(PromptTarget.Mode(mode), library.searchPrompts("needle", PromptSource.PRESET).single().target)
        assertEquals(PromptTarget.Mode(mode), library.searchPrompts("语气").single().target)
        assertEquals(PromptTarget.Mode(imported), library.searchPrompts("全速前进").single().target)
        assertEquals(PromptTarget.Mode(imported), library.searchPrompts("航速").single().target)
        assertTrue(library.searchPrompts("对话模板").none { it.target is PromptTarget.RawPreset })
        assertTrue(library.searchPrompts("绕开暗礁").single().target is PromptTarget.RawPreset)
        val other = withPresets("对话模板" to raw, "独立文件" to raw)
        assertEquals(listOf("对话模板", "独立文件"), other.searchPrompts("语气").map { it.path })
    }

    @Test
    fun searchesEverySourceIncludingUnboundAndDisabledItemsInSourceOrder() = runBlocking {
        val other = assistant.copy(id = Assistant().id, name = "水手")
        val library = settings.copy(lorebooks = listOf(book), assistants = listOf(assistant, other))
        val hits = library.searchPrompts("  needle  ")
        assertEquals(
            listOf(PromptSource.LOREBOOK, PromptSource.EMBEDDED, PromptSource.EMBEDDED, PromptSource.PRESET),
            hits.map { it.source },
        )
        assertEquals(listOf(false, false, false, false), hits.map { it.enabled })
        assertEquals(listOf("地图 › 港口", "船长 › 手册 › 群岛", "水手 › 手册 › 群岛", "对话模板"), hits.map { it.path })
        assertEquals(PromptTarget.Entry(book.id, entry), hits[0].target)
        assertEquals(PromptTarget.Embedded(other.id, embedded, 0), hits[2].target)
        assertEquals(PromptTarget.Mode(mode), hits.last().target)
        for (source in PromptSource.entries) {
            assertEquals(hits.filter { it.source == source }, library.searchPrompts("needle", source))
        }
    }

    @Test
    fun searchesMetadataAndBothKeyListsLiterallyWithoutDuplicatingTheSameEntry() = runBlocking {
        for ((query, field) in listOf(
            "地图" to PromptField.NAME, "航线" to PromptField.DESCRIPTION, "灯塔" to PromptField.NAME,
            "港口" to PromptField.GROUP, "灯光" to PromptField.KEYWORD, "海雾" to PromptField.SECONDARY_KEY,
            "手册" to PromptField.NAME, "水文" to PromptField.DESCRIPTION, "船长" to PromptField.CHARACTER,
            "航海家" to PromptField.CHARACTER, "塔楼" to PromptField.NAME, "群岛" to PromptField.GROUP,
            "a{1,2}" to PromptField.KEYWORD, "星图" to PromptField.SECONDARY_KEY,
            "语气" to PromptField.NAME, "对话模板" to PromptField.GROUP,
        )) {
            val match = settings.searchPrompts(query).single().match
            assertEquals(query, field, match.field)
            assertEquals(query, match.snippet.substring(match.highlight))
        }
        assertTrue(settings.searchPrompts(" \t\n").isEmpty())
        assertTrue(settings.searchPrompts(".*").isEmpty())
    }

    @Test
    fun bodySelectionAndBoundedPreviewKeepUtf16OffsetsAfterLineBreaksAndEmoji() = runBlocking {
        val text = "文".repeat(16_384) + "🌊" + "\n".repeat(17) + "Needle" + "水".repeat(101) + "🌊尾"
        val match = settings.copy(modeInjections = listOf(mode.copy(content = text)))
            .searchPrompts("needle").last().match
        assertEquals(PromptField.CONTENT, match.field)
        assertEquals("Needle", text.substring(match.range))
        assertEquals("Needle", match.snippet.substring(match.highlight))
        assertTrue(match.snippet.startsWith("…🌊"))
        assertTrue(match.snippet.endsWith("水…"))
        assertTrue(match.snippet.length < 140)
        assertFalse(match.snippet.contains('\n'))
    }

    @Test
    fun materializedCardOriginalsAreSeparateAndCannotOverwriteTheLibraryOrCard() = runBlocking {
        val imported = book.copy(isCharacterBook = true, entries = listOf(entry.copy(content = inline.content)))
        val bound = assistant.copy(lorebookIds = setOf(imported.id))
        for (card in listOf(bound)) {
            val library = settings.copy(lorebooks = listOf(imported), assistants = listOf(card), modeInjections = emptyList())
            assertEquals(PromptSource.LOREBOOK, library.searchPrompts("needle").single().source)
            val snapshot = library.searchPrompts("needle", PromptSource.CARD_ORIGINAL).single()
            assertEquals(PromptSource.CARD_ORIGINAL, snapshot.source)
            assertNull((snapshot.target as PromptTarget.Embedded).saveEntry(library, inline.copy(content = "changed")))
        }
    }

    @Test
    fun editsFollowBookAndEntryIdsAndPreserveNewerSiblingChanges() = runBlocking {
        val target = settings.searchPrompts("海雾").single().target as PromptTarget.Entry
        val otherBook = Lorebook(name = book.name, entries = listOf(entry))
        val sibling = RegexInjection(name = entry.name, content = "another")
        val latestBook = book.copy(name = "新书名", entries = listOf(sibling, entry))
        val latest = settings.copy(lorebooks = listOf(otherBook, latestBook))
        val edited = entry.copy(content = "changed")
        val saved = requireNotNull(target.save(latest, edited))
        assertEquals(listOf(otherBook, latestBook.copy(entries = listOf(sibling, edited))), saved.lorebooks)
        assertNull(target.save(latest.copy(lorebooks = listOf(otherBook)), edited))
        assertNull(target.save(saved, entry))
        assertNull(PromptTarget.Book(book).save(latest, book))
        assertNull(PromptTarget.Mode(mode).save(settings.copy(modeInjections = emptyList()), mode))
        assertEquals(listOf(mode.copy(enabled = true)), PromptTarget.Mode(mode).save(saved, mode.copy(enabled = true))?.modeInjections)
    }

    @Test
    fun embeddedEditsAreScopedToOwnerAndSlotEvenWithRepeatedNumericIds() = runBlocking {
        val first = inline.copy(comment = "另一条", content = "different")
        val shared = embedded.copy(entries = listOf(first, inline))
        val owner = assistant.copy(tavernData = TavernCharacterData(embeddedBook = shared))
        val library = settings.copy(assistants = listOf(assistant, owner.copy(id = Assistant().id)))
        val target = library.searchPrompts("塔楼").last().target as PromptTarget.Embedded
        val replacement = inline.copy(content = "changed")
        val saved = requireNotNull(target.saveEntry(library, replacement))
        assertSame(assistant, saved.assistants.first())
        val expected = shared.copy(entries = listOf(first, replacement))
        assertEquals(expected, saved.assistants.last().tavernData?.embeddedBook)
        assertNull(target.saveEntry(saved, inline))
        assertNull(target.saveEntry(settings, inline))
        val metadata = library.searchPrompts("手册").last().target as PromptTarget.Embedded
        val renamed = requireNotNull(metadata.saveMetadata(saved, "新名称", "新描述"))
        assertEquals(expected.copy(name = "新名称", description = "新描述"), renamed.assistants.last().tavernData?.embeddedBook)
    }
}
