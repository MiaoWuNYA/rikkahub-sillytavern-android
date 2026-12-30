package me.rerere.rikkahub.data.ai.transformers

import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.st.runtime.insertMessageVariableRows
import me.rerere.rikkahub.data.st.runtime.parseRuntimeChatInserts
import me.rerere.rikkahub.data.st.runtime.TavernVariableStore as Store
import me.rerere.rikkahub.ui.components.ai.SlashVarOp
import me.rerere.rikkahub.ui.components.ai.applyMacroVarSlash
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TavernPromptVariablesTest {
    @get:Rule val temp = TemporaryFolder()
    private val file get() = File(temp.root, "vars.json")
    private val a = Uuid.random()
    private val b = Uuid.random()
    private val key = a.toString()

    @Before fun setup() {
        Store.clearForTest()
        Store.initialize(file)
    }

    @After fun finish() = Store.clearForTest()

    @Test fun `new messages keep swipe arrays and fill missing rows at the actual message index`() {
        val items = parseRuntimeChatInserts("""[{"message":"new","data":{"hp":7}},{"message":"last"}]""")
        val rows = Json.parseToJsonElement("""[[{"a":1},{"b":2}]]""") as JsonArray
        assertEquals(
            """[[{"a":1},{"b":2}],[{}],[{"hp":7}],[{}]]""",
            rows.insertMessageVariableRows(2, items).toString(),
        )
        assertEquals(
            """[[{"hp":7}],[{}],[{"a":1},{"b":2}]]""",
            rows.insertMessageVariableRows(0, items).toString(),
        )
    }

    @Test fun `stale swipe edits cannot restore deleted rows or overwrite inserted rows`() {
        val before = Json.parseToJsonElement("""[[{"id":0}],[{"id":1}]]""") as JsonArray
        val edit = Json.parseToJsonElement("""[[{"id":2}],[{"id":1}]]""") as JsonArray
        Store.replaceMessageVars(key, before)
        Store.updateMessageVars(key) { JsonArray(it.drop(1)) }
        val afterDelete = Store.getMessageVars(key) as JsonArray
        assertFalse(Store.replaceMessageVarsIfCurrent(key, before, edit))
        assertEquals(JsonArray(before.drop(1)), Store.getMessageVars(key))
        Store.updateMessageVars(key) { JsonArray(it + before.first()) }
        assertFalse(Store.replaceMessageVarsIfCurrent(key, afterDelete, edit))
        val latest = Store.getMessageVars(key) as JsonArray
        assertEquals(JsonArray(before.reversed()), latest)
        assertTrue(Store.replaceMessageVarsIfCurrent(key, latest, edit))
        assertEquals(edit, Store.getMessageVars(key))
    }

    @Test fun `before load all writes fail without poisoning the disk snapshot`() = runBlocking {
        Store.clearForTest()
        val empty = Json.parseToJsonElement("{}").jsonObject
        val writes = listOf<() -> Unit>(
            { Store.macroSet(null, "n", "bad") }, { Store.macroInc(key, "n") }, { Store.macroDelete(null, "saved") },
            { Store.macroSetAtKey(key, "k", "a", "1") }, { Store.removeChat(key) },
            { Store.replaceGlobal(empty) }, { Store.replaceChat(key, empty) }, { Store.replaceScoped("x", empty) },
            { Store.mergeGlobal(empty, empty) }, { Store.replaceMessageVars(key, JsonNull) },
            { Store.importLegacy(mapOf("n" to "bad"), emptyMap()) }, { Store.beginPrompt(key, "turn") },
        )
        writes.forEach { assertTrue(runCatching(it).exceptionOrNull() is IllegalStateException) }
        file.writeText("""{"global":{"saved":1},"deletedGlobalKeys":["n"],"chats":{"$key":{"n":9}}}""")
        Store.initialize(file)
        assertEquals("1", Store.macroGet(null, "saved"))
        assertEquals("9", Store.macroGet(key, "n"))
        assertTrue(Store.isDeleted(null, "n"))
        Store.validateSnapshot(Store.flushForBackup())
    }

    @Test fun `slash commands share typed state and distinguish absent and null`() = runBlocking {
        val json = """{"pin":"001","n":1.5,"arr":[1],"obj":{"ok":true},"blank":"","nil":null}"""
        Store.replaceChat(key, Json.parseToJsonElement(json).jsonObject)
        Store.macroSetAtKey(key, "obj", "new", "x")
        Store.replaceGlobal(Json.parseToJsonElement("""{"flag":false}""").jsonObject)
        assertEquals("001", applyMacroVarSlash(null, SlashVarOp.GET, "pin", "", key))
        assertTrue(Store.macroHas(key, "nil"))
        assertTrue(Store.macroHas(key, "blank"))
        assertFalse(Store.macroHas(key, "missing"))
        assertEquals("false", Store.macroGet(null, "flag"))
        assertEquals("2.5", Store.macroInc(key, "n"))
        Store.macroAdd(key, "arr", "cat")
        Store.macroSet(key, "k", "001")
        assertEquals(JsonPrimitive(2.5), Store.getChat(key)["n"])
        assertEquals(JsonPrimitive("001"), Store.getChat(key)["k"])
        assertEquals(JsonNull, Store.getChat(key)["nil"])
        assertEquals("""[1,"cat"]""", Store.macroGet(key, "arr"))
        assertEquals("""{"ok":true,"new":"x"}""", Store.macroGet(key, "obj"))
        applyMacroVarSlash(null, SlashVarOp.SET, "k", "updated", key)
        assertEquals("updated", applyMacroVarSlash(null, SlashVarOp.GET, "k", "", key))
        assertEquals("001", applyMacroVarSlash(null, SlashVarOp.GET, "pin", "", key))
        assertNull(Store.macroGet(b.toString(), "pin"))
    }

    @Test fun `prompt receipt commits once across retries and cold restart`() = runBlocking {
        val p1 = Store.beginPrompt(key, "turn-1")
        assertTrue(p1.writable)
        assertEquals("1", p1.inc(key, "n"))
        assertEquals("1", p1.inc(null, "g"))
        assertTrue(Store.commitPrompt(p1))
        val version = Store.mutationVersion
        val retry = Store.beginPrompt(key, "turn-1")
        assertFalse(retry.writable)
        assertTrue(Store.commitPrompt(retry))
        assertEquals(version, Store.mutationVersion)
        setup()
        val afterRestart = Store.beginPrompt(key, "turn-1")
        assertFalse(afterRestart.writable)
        assertEquals("1", Store.macroGet(key, "n"))
        assertEquals("1", Store.macroGet(null, "g"))
    }

    @Test fun `simultaneous prompt commits serialize without losing increments`() = runBlocking {
        val results = listOf(a, b).map { chat ->
            async(Dispatchers.Default) {
                while (true) {
                    val p = Store.beginPrompt(chat.toString(), "turn-g")
                    val v = p.inc(null, "score")
                    if (Store.commitPrompt(p)) return@async v
                }
                error("unreachable")
            }
        }.awaitAll()
        assertEquals(setOf("1", "2"), results.toSet())
        assertEquals("2", Store.macroGet(null, "score"))
    }

    @Test fun `v1 migration archives conflicts and tombstones survive repeated imports`() = runBlocking {
        file.writeText("""{"version":1,"global":{"old":4},"chats":{"$key":{"k":true}}}""")
        setup()
        val globals = mapOf("old" to "stale")
        val chats = mapOf(key to mapOf("k" to "stale", "n" to "001"))
        assertEquals(2, Store.importLegacy(globals, chats))
        assertEquals("true", Store.macroGet(key, "k"))
        assertEquals("001", Store.macroGet(key, "n"))
        assertEquals("4", Store.macroGet(null, "old"))
        Store.macroDelete(key, "k")
        Store.macroDelete(null, "old")
        Store.flushForBackup()
        val snapshot = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals(2, snapshot.getValue("legacyConflicts").jsonObject.size)
        setup()
        assertEquals(0, Store.importLegacy(globals, chats))
        assertTrue(Store.isDeleted(null, "old"))
        assertTrue(Store.isDeleted(key, "k"))
        assertNull(Store.macroGet(key, "k"))
        assertNull(Store.macroGet(null, "old"))
        assertEquals("001", Store.macroGet(key, "n"))
    }

    @Test fun `failed publish does not commit the turn or mutate store`() = runBlocking {
        val p = Store.beginPrompt(key, "turn-fail")
        p.inc(key, "n")
        check(file.mkdir())
        assertTrue(runCatching { Store.commitPrompt(p) }.isFailure)
        assertNull(Store.macroGet(key, "n"))
        check(file.delete())
        val p2 = Store.beginPrompt(key, "turn-fail")
        assertTrue(p2.writable)
        assertEquals("1", p2.inc(key, "n"))
        assertTrue(Store.commitPrompt(p2))
        assertEquals("1", Store.macroGet(key, "n"))
    }

    @Test fun `corrupt snapshot cannot be silently overwritten`() = runBlocking {
        file.writeText("{truncated")
        assertTrue(runCatching { setup() }.isFailure)
        assertTrue(runCatching { Store.flushForBackup() }.isFailure)
        assertEquals("{truncated", file.readText())
    }
}
