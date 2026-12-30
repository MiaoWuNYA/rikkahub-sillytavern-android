package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Persona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class EffectivePersonaTest {
    private val card = Uuid.random()
    private val other = Uuid.random()
    private val global = Persona(name = "global", description = "shared")
    private val bound = Persona(name = "local", description = "private", lockedCharacterIds = listOf(card))

    @Test
    fun firstEnabledBindingWinsWithOrWithoutGlobalSelection() {
        val disabled = bound.copy(id = Uuid.random(), enabled = false)
        val second = bound.copy(id = Uuid.random(), lockedCharacterIds = listOf(card, other))
        val settings = Settings(personas = listOf(global, disabled, bound, second), activePersonaId = global.id)
        assertEquals(bound, settings.resolveEffectivePersona(card))
        assertEquals(bound, settings.copy(activePersonaId = null).resolveEffectivePersona(card))
        assertEquals(second, settings.resolveEffectivePersona(other))
        assertEquals(global, settings.resolveEffectivePersona(null))
        assertEquals(global.id, settings.activePersonaId)
    }

    @Test
    fun fallbackRequiresAnEnabledUnrestrictedSelection() {
        val settings = Settings(personas = listOf(bound.copy(enabled = false), global), activePersonaId = global.id)
        assertEquals(global, settings.resolveEffectivePersona(card))
        assertNull(settings.copy(activePersonaId = bound.id).resolveEffectivePersona(card))
        assertNull(settings.copy(activePersonaId = null).resolveEffectivePersona(card))
        assertNull(settings.copy(activePersonaId = Uuid.random()).resolveEffectivePersona(card))
        val restricted = Settings(personas = listOf(bound, global), activePersonaId = bound.id)
        assertNull(restricted.resolveEffectivePersona(other))
        assertNull(restricted.resolveEffectivePersona(null))
        assertNull(Settings(personas = listOf(global.copy(enabled = false)), activePersonaId = global.id).resolveEffectivePersona(card))
    }

    @Test
    fun macrosUseTheSameBindingAndDoNotExposeItOnOtherCards() {
        val settings = Settings(
            displaySetting = DisplaySetting(userNickname = "nickname"),
            personas = listOf(global, bound),
            activePersonaId = global.id,
        )
        fun macros(id: Uuid, snapshot: Settings): List<String> {
            val ctx = PlaceholderCtx(
                context = null,
                settingsStore = null,
                settings = snapshot,
                model = Model(),
                assistant = Assistant(id = id),
                messages = emptyList(),
            )
            return listOf("user", "persona").map { DefaultPlaceholderProvider.placeholders.getValue(it).resolver(ctx) }
        }
        assertEquals(listOf("local", "private"), macros(card, settings))
        assertEquals(listOf("global", "shared"), macros(other, settings))
        assertEquals(listOf("nickname", ""), macros(other, settings.copy(activePersonaId = bound.id)))
    }
}
