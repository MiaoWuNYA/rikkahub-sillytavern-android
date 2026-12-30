package me.rerere.rikkahub.plugin

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.allRegexesOf
import me.rerere.rikkahub.data.datastore.globalRegexesOf
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.data.st.regex.mergeActiveRegexScripts
import me.rerere.rikkahub.plugin.loader.LoadedPlugin
import me.rerere.rikkahub.plugin.loader.PluginSandbox
import me.rerere.rikkahub.plugin.loader.enabledFor
import me.rerere.rikkahub.plugin.manager.PluginFrontendScripts
import me.rerere.rikkahub.plugin.model.PluginFrontend
import me.rerere.rikkahub.plugin.model.PluginFrontendPayload
import me.rerere.rikkahub.plugin.model.PluginFrontendScript
import me.rerere.rikkahub.plugin.model.PluginFrontendStyle
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginManifest
import me.rerere.rikkahub.plugin.model.PluginRegex
import me.rerere.rikkahub.plugin.model.PluginScope
import me.rerere.rikkahub.plugin.model.PluginScope.Mode
import me.rerere.rikkahub.plugin.runtime.PluginRegexRegistry
import me.rerere.rikkahub.plugin.ui.miniAppOwner
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.uuid.Uuid

class PluginScopeTest {
    @get:Rule val folder = TemporaryFolder()

    private val assistant = Assistant(name = "Same")
    private val card = Assistant(name = "Same", tavernData = TavernCharacterData(name = "Same"))
    private val only = PluginScope(Mode.ONLY, setOf(card.id))
    private val except = PluginScope(Mode.EXCEPT, setOf(card.id))

    private fun plugin(id: String, scope: PluginScope = PluginScope.All) = PluginInfo(
        manifest = PluginManifest(id, id, "", "1", "user", "", regexes = listOf(PluginRegex(id, id))),
        directory = File(id),
        isEnabled = true,
        scope = scope,
    )

    @Test
    fun `missing legacy scope inherits master switch and invalid scope does not become global`() {
        val old = plugin("old", PluginScope.decode(null))
        for (id in listOf(null, assistant.id, card.id)) {
            assertTrue(old.isActiveFor(id))
            assertFalse(old.copy(isEnabled = false).isActiveFor(id))
            assertFalse(old.copy(loadError = "broken").isActiveFor(id))
        }
        for (bad in listOf("", "{}", """{"mode":"UNKNOWN","assistantIds":[]}""", """{"mode":"EXCEPT","assistantIds":["bad"]}""")) {
            assertFalse(PluginScope.decode(bad).allows(card.id))
        }
    }

    @Test
    fun `selection survives serialization rename and master toggles and never matches by card name`() {
        for (scope in listOf(PluginScope.All, only, except, only.copy(assistantIds = setOf(assistant.id, card.id)))) {
            assertEquals(scope, PluginScope.decode(Json.encodeToString(scope)))
        }
        val restricted = plugin("restricted", only)
        assertTrue(restricted.isActiveFor(card.copy(name = "Renamed").id))
        assertFalse(restricted.isActiveFor(assistant.id))
        assertFalse(restricted.isActiveFor(card.copy(id = Uuid.random()).id))
        assertFalse(restricted.copy(isEnabled = false).isActiveFor(card.id))
        assertTrue(restricted.copy(isEnabled = false).copy(isEnabled = true).isActiveFor(card.id))
        assertFalse(only.copy(assistantIds = emptySet()).allows(card.id))
        assertTrue(except.copy(assistantIds = emptySet()).allows(card.id))
        assertFalse(only.allows(null))
        assertFalse(except.allows(null))
    }

    @Test
    fun `loaded tool and prompt sources stay sorted and isolated across interleaved requests`() {
        // 不初始化 QuickJS，也不发起网络请求。
        val sandbox = PluginSandbox(OkHttpClient())
        val loaded = listOf(
            plugin("z", except), plugin("c", only), plugin("a"),
            plugin("disabled").copy(isEnabled = false), plugin("broken").copy(loadError = "bad"),
        ).map { LoadedPlugin(it, sandbox) }
        fun sources(id: Uuid) = loaded.enabledFor(id).map { it.id }
        assertEquals(listOf("a", "c"), sources(card.id))
        assertEquals(listOf("a", "z"), sources(assistant.id))
        assertEquals(listOf("a", "c"), sources(card.id))
    }

    @Test
    fun `mini app shortcut follows active selection while drawer follows conversation owner`() {
        val settings = Settings(assistants = listOf(assistant, card), assistantId = assistant.id)
        val scoped = plugin("mini", only)
        assertFalse(scoped.isActiveFor(settings.miniAppOwner(null)))
        assertTrue(scoped.isActiveFor(settings.miniAppOwner(card.id)))
        val switched = settings.copy(assistantId = card.id)
        assertTrue(scoped.isActiveFor(switched.miniAppOwner(null)))
        assertFalse(scoped.isActiveFor(switched.miniAppOwner(assistant.id)))
        assertFalse(scoped.isActiveFor(switched.miniAppOwner(Uuid.random())))
        assertFalse(scoped.isActiveFor(switched.copy(init = true).miniAppOwner(null)))
    }

    @Test
    fun `frontend styles and scripts require the assistant and respect per script switches`() {
        val dir = folder.newFolder()
        File(dir, "on.js").writeText("enabled")
        File(dir, "off.js").writeText("disabled")
        File(dir, "style.css").writeText("body { color: red; }")
        val frontend = PluginFrontend(
            scripts = listOf(PluginFrontendScript(entry = "on.js"), PluginFrontendScript(entry = "off.js", id = "off")),
            styles = listOf(PluginFrontendStyle(entry = "style.css")),
        )
        val base = plugin("front", only)
        val info = base.copy(directory = dir, manifest = base.manifest.copy(frontend = frontend), disabledFrontendScripts = setOf("off"))
        fun ids(id: Uuid, item: PluginInfo = info) = Json.decodeFromString<List<PluginFrontendPayload>>(
            PluginFrontendScripts.build(listOf(item), id),
        ).map { it.id }
        assertEquals(listOf("front::style::style.css", "front::on.js"), ids(card.id))
        assertTrue(ids(assistant.id).isEmpty())
        assertTrue(ids(card.id, info.copy(scope = except)).isEmpty())
        assertTrue(ids(card.id, info.copy(isEnabled = false)).isEmpty())
        assertTrue(ids(card.id, info.copy(loadError = "bad")).isEmpty())
    }

    @Test
    fun `regex lookup keeps scopes across displays prompts exports and live changes`() {
        val settings = Settings(assistants = listOf(assistant, card), assistantId = assistant.id, regexGroups = emptyList())
        val global = plugin("global")
        val scoped = plugin("card", only)
        val prompt = scoped.copy(manifest = scoped.manifest.copy(regexes = listOf(PluginRegex("card", "card", promptOnly = true))))
        try {
            PluginRegexRegistry.update(listOf(global, prompt, plugin("rest", except), plugin("bad").copy(loadError = "bad")))
            assertEquals(listOf("global"), settings.globalRegexes.map { it.name })
            assertEquals(listOf("global", "card"), settings.globalRegexesFor(card.id).map { it.name })
            assertEquals(listOf("global", "card"), settings.globalRegexesOf(card).map { it.name })
            assertEquals(listOf("global", "rest"), settings.globalRegexesOf(assistant).map { it.name })
            assertEquals(listOf("global"), settings.allRegexesOf(card).map { it.name })
            assertEquals(listOf("global", "card"), mergeActiveRegexScripts(settings, card).map { it.findRegex })
            PluginRegexRegistry.update(listOf(scoped.copy(scope = except), global.copy(isEnabled = false)))
            assertTrue(settings.globalRegexesOf(card).isEmpty())
            assertEquals(listOf("card"), settings.globalRegexesOf(assistant).map { it.name })
        } finally {
            PluginRegexRegistry.update(emptyList())
        }
    }
}
