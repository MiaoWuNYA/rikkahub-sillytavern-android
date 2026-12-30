package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryToolNames
import me.rerere.rikkahub.data.ai.tools.buildMemoryTools
import me.rerere.rikkahub.data.repository.FakeMemoryDAO
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.sync.MemoryConsolidationSnapshots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ConsolidationMemoryToolsTest {
    @get:Rule val temp = TemporaryFolder()
    private val repo = MemoryRepository(FakeMemoryDAO())
    private val owner = "assistant"
    private val path = "/profile.md"
    private val completed = AgentEvent.Finished(UIMessage.assistant("done"), AgentFinishReason.Completed)

    private fun args(version: String) = buildJsonObject {
        put("path", path)
        put("content", "updated")
        put("if_version", version)
    }

    @Test fun failedSnapshotStopsPreparationAndSuccessfulGrantStaysLocal() = runBlocking {
        repo.writeFile(owner, path, "original")
        val files = repo.getFiles(owner)
        val failure = runCatching {
            consolidationMemoryTools(owner, files, false) { throw IOException("disk full") }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(files, repo.getFiles(owner))
        var snapshots = 0
        val staging = consolidationMemoryTools(owner, files, false) { snapshots++ }
        val tools = staging.tools
        assertEquals(1, snapshots)
        assertFalse(tools.any { it.name == MemoryToolNames.DELETE })
        val write = tools.single { it.name == MemoryToolNames.WRITE }
        val input = args(files.single().version)
        assertFalse(write.needsApproval(input))
        write.execute(input)
        assertEquals("updated", staging.completedFiles(completed)!!.single().content)
        assertEquals(files, repo.getFiles(owner))
        assertTrue(buildMemoryTools(repo, owner).single { it.name == write.name }.needsApproval(input))
    }

    @Test fun cancelledOrIncompleteMergeCannotPublishAnEarlyDeletion() = runBlocking {
        repo.writeFile(owner, path, "original")
        val files = repo.getFiles(owner)
        val staging = consolidationMemoryTools(owner, files, true) {}
        val delete = staging.tools.single { it.name == MemoryToolNames.DELETE }
        val input = args(files.single().version)
        assertFalse(delete.needsApproval(input))
        delete.execute(input)
        val list = staging.tools.single { it.name == MemoryToolNames.LIST }
        assertEquals("{\"files\":[]}", (list.execute(input).single() as UIMessagePart.Text).text)
        assertNull(staging.completedFiles(completed.copy(reason = AgentFinishReason.AwaitingApproval(setOf("pending")))))
        assertNull(staging.completedFiles(completed.copy(reason = AgentFinishReason.StepLimitReached)))
        val failedWrite = staging.tools.single { it.name == MemoryToolNames.WRITE }.execute(input)
        val failed = UIMessagePart.Tool("write", MemoryToolNames.WRITE, input.toString(), failedWrite)
        assertNull(staging.completedFiles(completed.copy(message = completed.message.copy(parts = listOf(failed)))))
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            cancel()
            staging.completedFiles(completed)
            error("cancelled merge returned files")
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertEquals(files, repo.getFiles(owner))
    }

    @Test fun emptyStoreSkipsSnapshotAndReadsSeeOnlyStagedChanges() = runBlocking {
        val staging = consolidationMemoryTools(owner, emptyList(), false) { error("unexpected snapshot") }
        val tools = staging.tools
        val write = tools.single { it.name == MemoryToolNames.WRITE }
        val written = write.execute(args("new")).single() as UIMessagePart.Text
        val version = Json.parseToJsonElement(written.text).jsonObject.getValue("version").jsonPrimitive.content
        assertTrue(repo.getFiles(owner).isEmpty())
        repo.writeFile(owner, path, "outside")
        val append = tools.single { it.name == MemoryToolNames.APPEND }
        append.execute(args(version))
        val read = tools.single { it.name == MemoryToolNames.READ }.execute(args(version)).single() as UIMessagePart.Text
        assertTrue(read.text.contains("updated\\nupdated\\n"))
        assertEquals("updated\nupdated\n", staging.completedFiles(completed)!!.single().content)
        assertEquals("outside", repo.getFile(owner, path)?.content)
    }

    @Test fun rotationIsPerNamespaceAndFailedPublicationKeepsAllPreviousSnapshots() = runBlocking {
        val snapshots = MemoryConsolidationSnapshots(temp.root)
        snapshots.save(owner, emptyList())
        assertTrue(temp.root.list()!!.isEmpty())
        snapshots.publish("__global__") { _, file -> file.writeText("global") }
        repeat(7) { index -> snapshots.publish(owner) { _, file -> file.writeText("$index") } }
        val before = snapshots.history()
        assertEquals(listOf("6", "5", "4", "3", "2"), before.filter { it.parentFile!!.name == owner }.map { it.readText() })
        assertEquals("global", before.single { it.parentFile!!.name == "__global__" }.readText())
        assertTrue(runCatching {
            snapshots.publish(owner) { _, file -> file.writeText("partial"); error("failed verification") }
        }.isFailure)
        assertTrue(runCatching { snapshots.publish("../other") { _, _ -> } }.isFailure)
        assertEquals(before, snapshots.history())
        assertFalse(temp.root.walk().any { it.name == "staging" })
    }
}
