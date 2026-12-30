package me.rerere.rikkahub.data.sync

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.model.MemoryFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Proxy
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MemoryBackupTest {
    @get:Rule val temp = TemporaryFolder()

    private fun file(path: String, content: String, owner: String = "source") =
        MemoryFileEntity(owner, path, content, 123L)

    @Test
    fun mergePreservesBothVersionsAndSkipsOnlyExactDuplicates() {
        val current = listOf(file("/profile.md", "local", "target"))
        val source = listOf(
            file("/profile.md", "---\nname: profile\n---\nold\n"),
            file("/profile-import-1.md", "reserved"),
            file("/copy.md", "local"),
            file("/repeat.md", "reserved"),
            file("/space.md", "local "),
        )
        val plan = planMemoryMerge(source, "target", current)
        assertEquals(2, plan.duplicates)
        assertEquals(1, plan.renamed)
        assertEquals(
            listOf(
                source[0].copy(assistantId = "target", path = "/profile-import-2.md"),
                source[1].copy(assistantId = "target"),
                source[4].copy(assistantId = "target"),
            ), plan.additions
        )
        assertTrue(planMemoryMerge(source, "target", current + plan.additions).additions.isEmpty())
        assertEquals("local", current.single().content)
    }

    @Test
    fun backupOpensReadOnlyWithoutLocalizedCollators() {
        assertEquals(SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS, MEMORY_BACKUP_OPEN_FLAGS)
        assertEquals(SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS, MEMORY_SNAPSHOT_OPEN_FLAGS)
    }

    @Test
    fun sqlNullIsRejectedBeforeBlobAccessButEmptyContentIsValid() {
        val type = Cursor::class.java
        for (column in 0..2) {
            var missing = true
            val cursor = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                assertEquals(column, args.single())
                when (method.name) {
                    "isNull" -> missing
                    "getBlob" -> if (missing) error("getBlob on SQL NULL") else byteArrayOf()
                    else -> error(method.name)
                }
            } as Cursor
            assertThrows(IllegalArgumentException::class.java) { cursor.requiredMemoryBlob(column) }
            missing = false
            assertTrue(cursor.requiredMemoryBlob(column).isEmpty())
        }
    }

    @Test
    fun failedCleanupPreservesOriginalFailureAndCancellation() {
        for (throws in listOf(false, true)) {
            val dir = object : File(temp.newFolder().path) {
                override fun delete(): Boolean = if (throws) throw SecurityException("denied") else false
            }
            for (primary in listOf(IllegalStateException("read"), CancellationException("cancel"))) {
                val failure = runCatching {
                    try {
                        throw primary
                    } finally {
                        dir.cleanupMemoryTempDirectory()
                    }
                }.exceptionOrNull()
                assertSame(primary, failure)
            }
            dir.cleanupMemoryTempDirectory()
        }
    }

    @Test
    fun longConflictPathIsValidAndMixedOwnersAreRejected() {
        val path = "/${"a".repeat(124)}.md"
        val source = listOf(file(path, "incoming"))
        val existing = listOf(file(path, "current", "target"))
        val renamed = planMemoryMerge(source, "target", existing).additions.single().path
        assertTrue(renamed != path && MemoryFile.normalizePath(renamed) == renamed)
        assertThrows(IllegalArgumentException::class.java) { planMemoryMerge(source + existing, "target", emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { planMemoryMerge(source, "other", existing) }
    }

    private fun zip(vararg names: String) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { out ->
            names.forEach { name ->
                out.putNextEntry(ZipEntry(name))
                out.write(ByteArray(1024) { 42 })
                out.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun onlySnapshotIsExposedAndSidecarsAreRemoved() = runBlocking {
        val data = zip("settings.json", "upload/image", "rikka_hub.db")
        withMemorySnapshot(temp.root, data.inputStream(), data.size.toLong(), 1024) { snapshot ->
            assertEquals(1024L, snapshot.length())
            assertEquals(setOf("backup.zip", "snapshot.db"), snapshot.parentFile!!.list()!!.toSet())
            snapshot.resolveSibling("snapshot.db-shm").writeText("test")
        }
        assertTrue(temp.root.list()!!.isEmpty())
    }

    @Test
    fun rejectsOversizeMissingOrIncompleteBackupsAndCleansUpAfterReadFailure() {
        val data = zip("rikka_hub.db")
        fun reject(bytes: ByteArray, archive: Long = 4096, db: Long = 1024) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { withMemorySnapshot(temp.root, bytes.inputStream(), archive, db) { error("unexpected read") } }
            }
            assertTrue(temp.root.list()!!.isEmpty())
        }
        reject(data, archive = data.size - 1L)
        reject(data, db = 1023)
        reject(zip("nested/rikka_hub.db"))
        reject(zip("rikka_hub.db", "rikka_hub-wal"))
        reject(zip("rikka_hub.db", "rikka_hub.db-wal"))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { withMemorySnapshot(temp.root, data.inputStream()) { error("invalid snapshot") } }
        }
        assertTrue(temp.root.list()!!.isEmpty())
    }
}
