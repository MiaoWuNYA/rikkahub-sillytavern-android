package me.rerere.rikkahub.plugin

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.ai.tools.PluginAuthorGuide
import me.rerere.rikkahub.plugin.loader.pluginScriptError
import me.rerere.rikkahub.plugin.manager.refreshRevision
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginManifest
import me.rerere.rikkahub.plugin.model.PluginSettingPatch
import me.rerere.rikkahub.plugin.settings.pendingColdRestarts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginReloadTest {
    private val plugin = PluginInfo(
        manifest = PluginManifest("food", "Food", "", "1", "user", "", entry = "index.js"),
        directory = File("plugins/food"),
        isEnabled = true,
        fileRevision = 3,
    )

    @Test
    fun `guide uses host exports for tools and detail cards`() {
        val guide = PluginAuthorGuide.TEXT
        assertTrue(guide.contains("exports.add_meal = function(args)"))
        assertTrue(guide.contains("exports.renderCard = function()"))
        assertFalse(guide.contains("export function"))
        assertTrue(guide.contains("requiresRestart:true"))
    }

    @Test
    fun `only pending cold patches and rollbacks require restart`() {
        val theme = PluginSettingPatch("themeId", JsonPrimitive("blue"))
        val cold = PluginSettingPatch("providers", JsonPrimitive(false))
        fun patches(vararg items: PluginSettingPatch) = plugin.copy(
            manifest = plugin.manifest.copy(settings = items.toList())
        )
        val mixed = patches(theme, cold)
        val applied = mapOf("food" to "1#providers=false")
        val pending = setOf("food")
        assertTrue(pendingColdRestarts(listOf(patches(theme)), emptyMap()).isEmpty())
        assertEquals(pending, pendingColdRestarts(listOf(mixed), emptyMap()))
        assertTrue(pendingColdRestarts(listOf(mixed), applied).isEmpty())
        assertTrue(pendingColdRestarts(listOf(mixed.copy(fileRevision = 4)), applied).isEmpty())
        assertEquals(pending, pendingColdRestarts(listOf(patches(cold.copy(value = JsonPrimitive(true)))), applied))
        assertEquals(pending, pendingColdRestarts(listOf(patches(theme)), applied))
        assertEquals(pending, pendingColdRestarts(emptyList(), applied))
        for (inactive in listOf(mixed.copy(isEnabled = false), mixed.copy(loadError = "broken"))) {
            assertTrue(pendingColdRestarts(listOf(inactive), emptyMap()).isEmpty())
            assertEquals(pending, pendingColdRestarts(listOf(inactive), applied))
        }
    }

    @Test
    fun `module errors retain the original diagnostic and explain host exports`() {
        for (code in listOf("export function f() {}", "export async function f() {}", "module.exports = {}")) {
            val error = pluginScriptError("entry.js", code, "SyntaxError: line 3")
            assertTrue(error.contains("entry.js: SyntaxError: line 3"))
            assertTrue(error.contains("exports.name = function(args)"))
        }
        assertEquals("entry.js: broken", pluginScriptError("entry.js", "exports.f = (", "broken"))
    }

    @Test
    fun `read only scans keep loaded revisions and detect new plugins`() {
        val scanned = plugin.copy(fileRevision = 0)
        fun scan(previous: PluginInfo?) = scanned.refreshRevision(previous, 4, forceAll = false, changedId = null)
        assertEquals(plugin.fileRevision, scan(plugin))
        assertEquals(4L, scan(null))
        assertEquals(4L, scan(plugin.copy(manifest = plugin.manifest.copy(entry = "old.js"))))
    }

    @Test
    fun `refresh and targeted writes invalidate equal manifests and notify state collectors`() {
        val scanned = plugin.copy(fileRevision = 0)
        val refreshed = scanned.refreshRevision(plugin, 4, forceAll = true, changedId = null)
        val written = scanned.refreshRevision(plugin, 4, forceAll = false, changedId = "food")
        assertEquals(4L, refreshed)
        assertEquals(4L, written)
        assertNotEquals(listOf(plugin), listOf(scanned.copy(fileRevision = written)))
    }

    @Test
    fun `unrelated writes preserve the revision unless manifest or directory changed`() {
        fun revision(info: PluginInfo) = info.refreshRevision(plugin, 4, forceAll = false, changedId = "other")
        assertEquals(3L, revision(plugin.copy(fileRevision = 0)))
        assertEquals(4L, revision(plugin.copy(manifest = plugin.manifest.copy(entry = "main.js"))))
        assertEquals(4L, revision(plugin.copy(directory = File("plugins/moved"))))
    }
}
