package me.rerere.rikkahub.data.ai.tools

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsControlToolTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun legacyMacroVariablesAreHiddenAndPreservedDuringEdits() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val disk = PreferenceDataStoreFactory.create(scope = scope) { temp.root.resolve("test.preferences_pb") }
            val store = SettingsStore(disk, scope)
            val global = mapOf("color" to "legacy-marker-global")
            val chats = mapOf("chat" to mapOf("color" to "legacy-marker-chat"))
            store.update { it.copy(macroGlobalVariables = global, macroChatVariables = chats) }
            val tool = buildSettingsControlTool(store)
            suspend fun call(action: String, vararg args: Pair<String, String>): JsonObject {
                val output = tool.execute(buildJsonObject {
                    put("action", action)
                    args.forEach { (key, value) -> put(key, value) }
                })
                return Json.parseToJsonElement((output.single() as UIMessagePart.Text).text).jsonObject
            }

            assertFalse(call("groups").getValue("groups").toString().contains("宏变量"))
            for (group in listOf("prompt", "other")) {
                val fields = call("fields", "group" to group).getValue("fields").jsonArray
                val paths = fields.map { it.jsonObject["path"] }
                assertFalse(JsonPrimitive("macroGlobalVariables") in paths)
                assertFalse(JsonPrimitive("macroChatVariables") in paths)
            }
            assertTrue(call("search", "query" to "legacy-marker").getValue("hits").jsonArray.isEmpty())
            val legacyPaths = listOf(
                "macroGlobalVariables", ".macroGlobalVariables.color",
                "macroChatVariables", "macroChatVariables.chat.color",
            )
            for (path in legacyPaths) {
                assertEquals(path, JsonPrimitive(false), call("get", "path" to path)["ok"])
                for (action in listOf("set", "add", "remove")) {
                    val result = call(action, "path" to path, "value" to "{}")
                    assertEquals("$action $path", JsonPrimitive(false), result["ok"])
                    assertTrue(result.toString(), result["error"].toString().contains("TavernVariableStore"))
                }
            }

            val newColor = !store.awaitLoaded().dynamicColor
            val result = call("set", "path" to "dynamicColor", "value" to newColor.toString())
            assertEquals(JsonPrimitive(true), result["ok"])
            val after = store.awaitLoaded()
            assertEquals(newColor, after.dynamicColor)
            assertEquals(global, after.macroGlobalVariables)
            assertEquals(chats, after.macroChatVariables)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }
}
