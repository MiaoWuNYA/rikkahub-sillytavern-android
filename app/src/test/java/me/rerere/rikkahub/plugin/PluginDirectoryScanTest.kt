package me.rerere.rikkahub.plugin

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.ai.tools.listPlugins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginDirectoryScanTest {
    @Test
    fun `list and reload report failed scans without reading cached state`() = runBlocking {
        for (action in listOf("list", "reload")) {
            val text = listPlugins(action, refresh = { forceAll ->
                assertEquals(action == "reload", forceAll)
                null
            }, pendingRestarts = { error("Unexpected cached state access") })
            val result = Json.parseToJsonElement(text).jsonObject
            assertEquals(JsonPrimitive(false), result["ok"])
            assertTrue(result.getValue("error").jsonPrimitive.content.contains("无法扫描插件目录"))
            assertFalse("plugins" in result)
            assertFalse("count" in result)
        }
    }

    @Test
    fun `empty directory is a successful scan with pending removals`() = runBlocking {
        val text = listPlugins("list", refresh = { emptyList() }, pendingRestarts = { setOf("removed") })
        val result = Json.parseToJsonElement(text).jsonObject
        assertEquals(JsonPrimitive(true), result["ok"])
        assertEquals(JsonPrimitive(true), result["requiresRestart"])
        assertEquals(JsonPrimitive(0), result["count"])
        assertTrue(result.getValue("plugins").jsonArray.isEmpty())
    }
}
