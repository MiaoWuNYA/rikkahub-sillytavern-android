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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mustWaitForUser
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.repository.FakeMemoryDAO
import me.rerere.rikkahub.data.repository.MemoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MandatoryToolApprovalTest {
    @get:Rule val temp = TemporaryFolder()

    private fun checkApproval(tool: Tool, args: JsonObject, required: Boolean) {
        assertEquals(tool.name, required, tool.needsApproval(args))
        assertEquals(tool.name, required, mustWaitForUser(tool.name, ToolApprovalState.Auto, args))
        assertFalse(mustWaitForUser(tool.name, ToolApprovalState.Approved, args))
        assertFalse(mustWaitForUser(tool.name, ToolApprovalState.Denied("no"), args))
    }

    @Test fun memoryAndShellRequireExplicitApprovalEvenWithAutoApprove() = runBlocking {
        val tools = buildMemoryTools(MemoryRepository(FakeMemoryDAO()), "assistant")
        tools.forEach { checkApproval(it, buildJsonObject {}, it.name !in setOf("memory_read", "memory_list")) }
        val shell = createShellTools().single()
        checkApproval(shell, buildJsonObject { put("command", "pwd") }, true)
        for (command in listOf("su", "/system/xbin/su -c id", "pwd; 'su'")) {
            val failure = runCatching { shell.execute(buildJsonObject { put("command", command) }) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException && failure.message == "su is not supported")
        }
    }

    @Test fun settingsProtectIdentityAndReportPatchRestart() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val disk = PreferenceDataStoreFactory.create(scope = scope) { temp.root.resolve("test.preferences_pb") }
            val store = SettingsStore(disk, scope)
            val before = store.awaitLoaded()
            val tool = buildSettingsControlTool(store)
            for (action in listOf("groups", "fields", "get", "search", " SET ", "Add", "remove")) {
                checkApproval(tool, buildJsonObject { put("action", action) }, action in listOf(" SET ", "Add", "remove"))
            }
            suspend fun call(action: String, path: String, value: String): JsonObject {
                val output = tool.execute(buildJsonObject {
                    put("action", action)
                    put("path", path)
                    put("value", value)
                    if (action == "remove") put("index", 0)
                })
                return Json.parseToJsonElement((output.single() as UIMessagePart.Text).text).jsonObject
            }
            val id = before.assistants.first().id
            for (path in listOf("assistantId", "assistants[0].id", ".assistants[$id]..useGlobalMemory", "assistants[0]", "assistants")) {
                val result = call(" SET ", path, "true")
                assertEquals(path, JsonPrimitive(false), result["ok"])
                assertTrue(path, result["error"].toString().contains("read-only"))
            }
            for (action in listOf("add", "remove")) {
                assertEquals(JsonPrimitive(false), call(action, "assistants", "{}")["ok"])
            }
            assertEquals(before, store.awaitLoaded())
            assertEquals(JsonPrimitive(false), call("set", "dynamicColor", "false")["requiresRestart"])
            assertEquals(JsonPrimitive(true), call("set", "assistants[0].name", "Updated")["requiresRestart"])
            assertEquals(id, store.awaitLoaded().assistants.first().id)
            for (action in listOf("add", "remove")) {
                val result = call(action, "huadengSettings.globalWorldbookNames", "Book")
                assertEquals(result.toString(), JsonPrimitive(true), result["requiresRestart"])
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }
}
