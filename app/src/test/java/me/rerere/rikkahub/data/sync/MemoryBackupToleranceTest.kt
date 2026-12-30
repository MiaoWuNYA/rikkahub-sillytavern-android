package me.rerere.rikkahub.data.sync

import me.rerere.rikkahub.data.model.MemoryFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBackupToleranceTest {
    private val boundary = "忆".repeat(MemoryFile.MAX_BYTES / 3).encodeToByteArray()

    private fun MemoryBackupRows.row(owner: String, path: String, content: ByteArray?) =
        add(owner.encodeToByteArray(), path.encodeToByteArray(), content, 123L)

    @Test
    fun oversizedLegacyFilesAreListedAndNeverMergedEvenWithValidSiblings() {
        val rows = MemoryBackupRows()
        rows.row("old", "/legacy/1.md", boundary + 1.toByte())
        rows.row("good", "/profile.md", boundary)
        rows.row("mixed", "/legacy/2.md", boundary + 1.toByte())
        rows.row("mixed", "/keep.md", byteArrayOf())
        val result = rows.preview()
        assertEquals(setOf("good", "mixed"), result.keys)
        assertEquals(listOf("old", "mixed"), result.skipped.map { it.assistantId })
        assertEquals(listOf("/legacy/1.md", "/legacy/2.md"), result.skipped.map { it.path })
        assertTrue(result.skipped.all { "48 KiB" in it.reason })
        val plan = planMemoryMerge(result.getValue("good"), "target", emptyList())
        assertEquals(boundary.decodeToString(), plan.additions.single().content)
        assertEquals("target", plan.additions.single().assistantId)
        assertEquals("", result.getValue("mixed").single().content)
    }

    @Test
    fun invalidRowsRemainVisibleEvenWhenNoGroupCanBeSelected() {
        val rows = MemoryBackupRows()
        rows.row("bad", "/broken.md", byteArrayOf(-1))
        rows.row("bad", "/null.md", null)
        rows.row("bad", "/../escape.md", boundary)
        rows.row("", "/profile.md", boundary)
        val result = rows.preview()
        assertTrue(result.isEmpty())
        assertEquals(4, result.skipped.size)
    }

    @Test
    fun skippedRowsStillCountTowardsTheFileLimit() {
        val rows = MemoryBackupRows()
        repeat(4096) { rows.row("old", "/legacy/$it.md", null) }
        assertThrows(IllegalArgumentException::class.java) { rows.row("good", "/ok.md", boundary) }
    }
}
