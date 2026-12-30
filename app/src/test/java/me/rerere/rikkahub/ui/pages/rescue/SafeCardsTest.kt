package me.rerere.rikkahub.ui.pages.rescue

import androidx.datastore.preferences.core.mutablePreferencesOf
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.normalized
import me.rerere.rikkahub.data.datastore.putSettings
import me.rerere.rikkahub.data.datastore.toSettings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.FrontendCardMode
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class SafeCardsTest {
    private val plain = Assistant(name = "same name")
    private val card = Assistant(
        name = plain.name,
        tavernData = TavernCharacterData(firstMessage = "<script>bad()</script>", extensionsRaw = "{broken"),
        frontendCardMode = FrontendCardMode.CONVERSATION,
        frontendCardPreferred = true,
        regexes = listOf(AssistantRegex(id = Uuid.random(), findRegex = "[")),
        lorebookIds = setOf(Uuid.random()),
        background = "file:///shared.png",
    )
    private val settings = Settings(assistants = listOf(plain, card), assistantId = card.id)

    @Test
    fun recentCardsUseAppendOrderAndSkipOrdinaryAssistantsBeforeLimiting() {
        val imports = List(7) { card.copy(id = Uuid.random(), tavernData = TavernCharacterData(creationDate = "${7 - it}")) }
        val current = settings.copy(assistants = imports + plain, assistantId = plain.id)
        assertEquals(imports.takeLast(5).reversed(), current.recentImportedCards())
    }

    @Test
    fun importTimeSurvivesReorderingAndLegacyCardsFillRemainingSlots() {
        val older = card.copy(id = Uuid.random(), cardImportedAtMillis = 100)
        val newer = card.copy(id = Uuid.random(), cardImportedAtMillis = 200)
        val current = settings.copy(assistants = listOf(newer, older, plain, card))
        assertEquals(listOf(newer, older, card), current.recentImportedCards())
    }

    @Test
    fun downgradeChangesOnlyRenderingAndRegexSwitchesAndIsIdempotent() {
        val latest = card.copy(systemPrompt = "edited after opening rescue")
        val before = settings.copy(assistants = listOf(plain, latest))
        val after = before.rescueCard(card.id, CardRescueAction.DOWNGRADE)
        val expected = latest.copy(frontendCardMode = FrontendCardMode.NATIVE, frontendCardPreferred = false, regexesEnabled = false)
        assertEquals(before.copy(assistants = listOf(plain, expected)), after)
        assertTrue(after.assistants.last().isDowngraded)
        assertEquals(after, after.rescueCard(card.id, CardRescueAction.DOWNGRADE))
    }

    @Test
    fun removalPrefersPlainFallbackAndLeavesOtherSelectionsAlone() {
        val other = card.copy(id = Uuid.random())
        val before = settings.copy(assistants = listOf(other, card, plain))
        val after = before.rescueCard(card.id, CardRescueAction.REMOVE)
        assertEquals(before.copy(assistants = listOf(other, plain), assistantId = plain.id), after)
        val switched = before.copy(assistantId = other.id)
        assertEquals(other.id, switched.rescueCard(card.id, CardRescueAction.REMOVE).assistantId)
        assertEquals(other.id, settings.copy(assistants = listOf(card, other)).rescueCard(card.id, CardRescueAction.REMOVE).assistantId)
    }

    @Test
    fun lastAssistantCanBeDowngradedButNeverRemovedAndStaleTargetsAreRejected() {
        val last = settings.copy(assistants = listOf(card))
        assertTrue(last.rescueCard(card.id, CardRescueAction.DOWNGRADE).assistants.single().isDowngraded)
        assertThrows(IllegalStateException::class.java) { last.rescueCard(card.id, CardRescueAction.REMOVE) }
        for (action in CardRescueAction.entries) {
            assertThrows(IllegalStateException::class.java) { settings.rescueCard(plain.id, action) }
            assertThrows(NoSuchElementException::class.java) { settings.rescueCard(Uuid.random(), action) }
        }
    }

    @Test
    fun placeholderAndCorruptAssistantPreferencesCannotBeEdited() {
        val badList = mutablePreferencesOf(SettingsStore.ASSISTANTS to "[broken")
        val badSelection = mutablePreferencesOf(
            SettingsStore.ASSISTANTS to JsonInstant.encodeToString(settings.assistants),
            SettingsStore.SELECT_ASSISTANT to "invalid",
        )
        for (source in listOf(settings.copy(init = true), badList.toSettings().normalized(), badSelection.toSettings().normalized())) {
            assertFalse(source.canEditAssistants)
            assertTrue(source.recentImportedCards().isEmpty())
            for (action in CardRescueAction.entries) {
                assertThrows(IllegalStateException::class.java) { source.rescueCard(card.id, action) }
            }
        }
    }

    @Test
    fun cardBindingsAndTavernDataSurvivePersistedDowngrade() {
        val prefs = mutablePreferencesOf(
            SettingsStore.ASSISTANTS to JsonInstant.encodeToString(settings.assistants),
            SettingsStore.SELECT_ASSISTANT to card.id.toString(),
            SettingsStore.LOREBOOKS to JsonInstant.encodeToString(card.lorebookIds.map { me.rerere.rikkahub.data.model.Lorebook(id = it, name = "Book") }),
        )
        val before = prefs.toSettings().normalized()
        prefs.putSettings(before.rescueCard(card.id, CardRescueAction.DOWNGRADE))
        val after = prefs.toSettings().assistants.last()
        assertEquals(card.lorebookIds, after.lorebookIds)
        assertEquals(card.tavernData, after.tavernData)
        assertTrue(after.isDowngraded)
    }
}
