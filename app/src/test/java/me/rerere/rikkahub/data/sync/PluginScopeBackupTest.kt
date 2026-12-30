package me.rerere.rikkahub.data.sync

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.sync.BackupManager.Companion.checkedSettingsObject
import me.rerere.rikkahub.data.sync.BackupManager.Companion.encodeSettings
import me.rerere.rikkahub.data.sync.BackupManager.Companion.pluginScopes
import me.rerere.rikkahub.plugin.model.PluginScope
import me.rerere.rikkahub.plugin.repository.PluginScopes
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginScopeBackupTest {
    private val assistant = Assistant()
    private val only = PluginScope(PluginScope.Mode.ONLY, setOf(assistant.id, Uuid.random()))
    private val except = PluginScope(PluginScope.Mode.EXCEPT, setOf(assistant.id))

    @Test fun legacyScopesMigrateOnceAndSurviveStagingAndFreshRestore() {
        val legacy = mutablePreferencesOf(stringPreferencesKey("plugin_config_private") to "private value")
        PluginScopes.restore(legacy, mapOf("one" to only, "two" to except))
        val local = mutablePreferencesOf()
        PluginScopes.migrate(local, legacy)
        val settings = Settings(assistants = listOf(assistant))
        val payload = JsonInstant.encodeSettings(settings, 5, pluginScopes = PluginScopes.snapshot(local))
        assertFalse(payload.contains("private value"))
        val scopes = JsonInstant.checkedSettingsObject(payload).pluginScopes()
        val staged = JsonInstant.encodeSettings(settings, 5, pluginScopes = scopes)
        val fresh = mutablePreferencesOf()
        PluginScopes.restore(fresh, JsonInstant.checkedSettingsObject(staged).pluginScopes()!!)
        PluginScopes.restore(legacy, mapOf("one" to PluginScope.All))
        PluginScopes.migrate(fresh, legacy)
        assertEquals(mapOf("one" to only, "two" to except), PluginScopes.snapshot(fresh))
        assertEquals(1, only.visibleCount(settings.assistants))
        assertEquals(0, only.visibleCount(emptyList()))
        fresh.remove(PluginScopes.key("one"))
        PluginScopes.migrate(fresh, legacy)
        assertFalse("one" in PluginScopes.snapshot(fresh))
    }

    @Test fun missingFieldsPreserveRestrictionsAndCorruptionNeverWidensThem() {
        val prefs = mutablePreferencesOf(PluginScopes.key("bad") to "{broken")
        val old = JsonInstant.checkedSettingsObject(JsonInstant.encodeSettings(Settings(), 1))
        assertNull(old.pluginScopes())
        PluginScopes.restore(prefs, old.pluginScopes().orEmpty())
        assertFalse(PluginScopes.snapshot(prefs).getValue("bad").allows(assistant.id))
        val invalid = JsonObject(old + ("huadengPluginScopes" to JsonPrimitive("bad")))
        assertTrue(runCatching { invalid.pluginScopes() }.isFailure)
    }
}
