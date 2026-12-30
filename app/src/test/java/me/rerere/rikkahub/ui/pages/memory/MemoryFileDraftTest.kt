package me.rerere.rikkahub.ui.pages.memory

import me.rerere.rikkahub.data.model.MemoryFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryFileDraftTest {
    @Test
    fun `missing lowercase md suffix has a distinct hint from an invalid directory`() {
        for (path in listOf("topics/food", "topics/food.MD", "topics/food.md.txt")) {
            assertTrue(memoryPathHint(path).contains("必须以小写 .md 结尾"))
        }
        assertTrue(memoryPathHint("topics//food.md").contains("路径无效"))
        assertEquals(memoryPathHint(""), memoryPathHint(" topics/food.md "))
    }

    @Test
    fun `UTF-8 bytes include metadata but character count only includes body code points`() {
        val size = MemoryFileSize("---\ntitle: 中\n---\nA中😀", "A中😀")
        assertEquals(27, size.bytes)
        assertEquals(3, size.characters)
    }

    @Test
    fun `exactly 48 KiB is writable and oversized files can shrink in stages`() {
        val body = "中".repeat(16 * 1024)
        val full = MemoryFileSize(body, body)
        assertFalse(full.overLimit)
        assertTrue(full.allowsWrite(0))
        val over = MemoryFileSize(body + "!", body + "!")
        assertTrue(over.overLimit)
        assertFalse(over.allowsWrite(0))
        assertFalse(over.allowsWrite(full.bytes))
        assertTrue(over.allowsWrite(over.bytes))
        assertTrue(over.allowsWrite(over.bytes + 1))
    }

    @Test
    fun `new draft tracks invalid paths and pending aliases even when saving is disabled`() {
        val empty = MemoryFileDraft.initial(null)
        assertEquals(MemoryFileDraft(), empty)
        assertNotEquals(empty, empty.copy(path = "topics/food"))
        assertNotEquals(empty, empty.copy(aliasInput = "饮食"))
        assertNotEquals(empty, empty.copy(body = "草稿"))
    }

    @Test
    fun `existing draft compares editable fields and reverting clears changes`() {
        val file = MemoryFile("/food.md", "---\ndescription: 偏好\naliases: [饮食]\n---\n正文", 0)
        val original = MemoryFileDraft.initial(file)
        assertEquals(MemoryFileDraft(title = "Food", description = "偏好", aliases = listOf("饮食"), body = "正文"), original)
        assertNotEquals(original, original.copy(title = ""))
        assertNotEquals(original, original.copy(description = ""))
        assertNotEquals(original, original.copy(aliases = emptyList()))
        assertEquals(original, original.copy(body = "修改").copy(body = "正文"))
    }
}
