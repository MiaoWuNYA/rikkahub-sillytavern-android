package me.rerere.rikkahub.data.db.migrations

import androidx.sqlite.db.SupportSQLiteDatabase
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull

private const val JSON_CHUNK_BYTES = 128 * 1024

internal enum class MigrationJsonColumn(private val table: String, private val column: String) {
    LEGACY_MESSAGES("ConversationEntity", "messages"),
    NODES("ConversationEntity", "nodes"),
    NODE_MESSAGES("message_node", "messages");

    fun forEachRow(db: SupportSQLiteDatabase, process: (id: String, json: String) -> Unit) {
        db.query("SELECT id, length(CAST($column AS BLOB)) FROM $table").use { rows ->
            while (rows.moveToNext()) {
                val id = rows.getString(0)
                process(id, readJson(db, id, rows.getInt(1)))
            }
        }
    }

    internal fun readJson(db: SupportSQLiteDatabase, id: String, byteCount: Int): String {
        // 限制进入 CursorWindow 的字节数，拼齐后再解码跨片段的 UTF-8 字符。
        val bytes = ByteArray(byteCount)
        var offset = 0
        while (offset < byteCount) {
            val size = minOf(JSON_CHUNK_BYTES, byteCount - offset)
            db.query(
                "SELECT substr(CAST($column AS BLOB), ?, ?) FROM $table WHERE id = ?",
                arrayOf<Any>(offset + 1, size, id)
            ).use { cursor ->
                check(cursor.moveToFirst()) { "Missing row $table/$id" }
                val chunk = cursor.getBlob(0)
                check(chunk.size == size) { "Incomplete $table.$column for $id at byte $offset" }
                chunk.copyInto(bytes, offset)
            }
            offset += size
        }
        return bytes.decodeSqliteJsonStrict()
    }
}

/**
 * 严格 UTF-8 解码，并无损兼容旧版 Android SQLite 留下的 3 字节 CESU-8 孤立代理对（ED A0 80..ED BF BF）：
 * - 合法 UTF-8 走零拷贝快路径；
 * - 合法 3 字节 CESU-8 代理码元还原为精确 UTF-16 Char（绝不静默替换成 U+FFFD）；
 * - 任何其他非法/截断字节序列抛出 CharacterCodingException。
 */
internal fun ByteArray.decodeSqliteJsonStrict(): String {
    try {
        return decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        // 回退到逐字节严格 UTF-8 + 3 字节 CESU-8 代理码元无损解码
    }
    val sb = StringBuilder(size)
    var i = 0
    while (i < size) {
        val b0 = this[i].toInt() and 0xFF
        when {
            b0 < 0x80 -> {
                sb.append(b0.toChar())
                i++
            }
            b0 in 0xC2..0xDF -> {
                if (i + 1 >= size) throw CharacterCodingException()
                val b1 = this[i + 1].toInt() and 0xFF
                if ((b1 and 0xC0) != 0x80) throw CharacterCodingException()
                sb.append((((b0 and 0x1F) shl 6) or (b1 and 0x3F)).toChar())
                i += 2
            }
            b0 in 0xE0..0xEF -> {
                if (i + 2 >= size) throw CharacterCodingException()
                val b1 = this[i + 1].toInt() and 0xFF
                val b2 = this[i + 2].toInt() and 0xFF
                if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80) throw CharacterCodingException()
                if (b0 == 0xE0 && b1 < 0xA0) throw CharacterCodingException()
                val codeUnit = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
                sb.append(codeUnit.toChar())
                i += 3
            }
            b0 in 0xF0..0xF4 -> {
                if (i + 3 >= size) throw CharacterCodingException()
                val b1 = this[i + 1].toInt() and 0xFF
                val b2 = this[i + 2].toInt() and 0xFF
                val b3 = this[i + 3].toInt() and 0xFF
                if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) {
                    throw CharacterCodingException()
                }
                val cp = ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or (b3 and 0x3F)
                if (cp < 0x10000 || cp > 0x10FFFF) throw CharacterCodingException()
                sb.append(Character.highSurrogate(cp))
                sb.append(Character.lowSurrogate(cp))
                i += 4
            }
            else -> throw CharacterCodingException()
        }
    }
    return sb.toString()
}

internal val partTypeMapping = mapOf(
    "Text" to "text",
    "UIMessagePart.Text" to "text",
    "me.rerere.ai.ui.UIMessagePart.Text" to "text",
    "Image" to "image",
    "UIMessagePart.Image" to "image",
    "me.rerere.ai.ui.UIMessagePart.Image" to "image",
    "Video" to "video",
    "UIMessagePart.Video" to "video",
    "me.rerere.ai.ui.UIMessagePart.Video" to "video",
    "Audio" to "audio",
    "UIMessagePart.Audio" to "audio",
    "me.rerere.ai.ui.UIMessagePart.Audio" to "audio",
    "Document" to "document",
    "UIMessagePart.Document" to "document",
    "me.rerere.ai.ui.UIMessagePart.Document" to "document",
    "Reasoning" to "reasoning",
    "UIMessagePart.Reasoning" to "reasoning",
    "me.rerere.ai.ui.UIMessagePart.Reasoning" to "reasoning",
    "Search" to "search",
    "UIMessagePart.Search" to "search",
    "me.rerere.ai.ui.UIMessagePart.Search" to "search",
    "ToolCall" to "tool_call",
    "UIMessagePart.ToolCall" to "tool_call",
    "me.rerere.ai.ui.UIMessagePart.ToolCall" to "tool_call",
    "ToolResult" to "tool_result",
    "UIMessagePart.ToolResult" to "tool_result",
    "me.rerere.ai.ui.UIMessagePart.ToolResult" to "tool_result",
    "Tool" to "tool",
    "UIMessagePart.Tool" to "tool",
    "me.rerere.ai.ui.UIMessagePart.Tool" to "tool",
)

internal fun migrateMessagesJson(messagesJson: String): String {
    return runCatching {
        val element = JsonInstant.parseToJsonElement(messagesJson)
        val migrated = migrateMessagesElement(element)
        if (migrated == element) messagesJson else JsonInstant.encodeToString(migrated)
    }.getOrElse { messagesJson }
}

internal fun migrateMessagesElement(element: JsonElement): JsonElement {
    val rootArray = element as? JsonArray ?: return element
    val migratedArray = JsonArray(
        rootArray.map { message ->
            val messageObject = message as? JsonObject ?: return@map message
            val partsElement = messageObject["parts"] as? JsonArray ?: return@map message
            val migratedParts = migratePartsArray(partsElement)
            if (migratedParts == partsElement) {
                message
            } else {
                JsonObject(messageObject.toMutableMap().apply {
                    put("parts", migratedParts)
                })
            }
        }
    )
    return if (migratedArray == rootArray) element else migratedArray
}

internal fun migratePartsArray(partsElement: JsonArray): JsonArray {
    return JsonArray(
        partsElement.map { part ->
            val partObject = part as? JsonObject ?: return@map part
            val typeValue = partObject["type"]?.jsonPrimitiveOrNull?.contentOrNull
            val mappedType = typeValue?.let { partTypeMapping[it] } ?: typeValue

            var updatedPart: JsonElement = part
            if (mappedType != null && mappedType != typeValue) {
                updatedPart = JsonObject(partObject.toMutableMap().apply {
                    put("type", JsonPrimitive(mappedType))
                })
            }

            val updatedObject = updatedPart as? JsonObject ?: return@map updatedPart
            val outputElement = updatedObject["output"] as? JsonArray ?: return@map updatedPart
            val migratedOutput = migratePartsArray(outputElement)
            if (migratedOutput == outputElement) {
                updatedPart
            } else {
                JsonObject(updatedObject.toMutableMap().apply {
                    put("output", migratedOutput)
                })
            }
        }
    )
}

/**
 * Safe ADD COLUMN — checks PRAGMA table_info before executing.
 * Prevents "duplicate column name" crashes when restoring backups from newer versions
 * that already contain the column. SQLite has no native ADD COLUMN IF NOT EXISTS.
 *
 * 表不存在时直接跳过：残缺备份缺的表交给恢复流程的结构对齐补齐，而不是让整次迁移崩掉。
 */
internal fun SupportSQLiteDatabase.addColumnIfNotExists(
    table: String,
    column: String,
    definition: String,
) {
    if (!hasTable(table)) return
    query("PRAGMA table_info($table)").use { cursor ->
        val nameIndex = cursor.getColumnIndex("name")
        while (cursor.moveToNext()) {
            if (cursor.getString(nameIndex) == column) return
        }
    }
    execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $definition")
}

/**
 * Safe DROP COLUMN — 表或列不存在时跳过。
 *
 * 合并上游时容易漏掉「上游通过 AutoMigration 删列」的步骤，留着这些列会让
 * 表结构与当前实体对不上（NOT NULL 且无默认值的列还会让后续插入直接失败）。
 */
internal fun SupportSQLiteDatabase.dropColumnIfNotExists(table: String, column: String) {
    if (!hasTable(table)) return
    var exists = false
    query("PRAGMA table_info(`$table`)").use { cursor ->
        val nameIndex = cursor.getColumnIndex("name")
        while (cursor.moveToNext()) {
            if (cursor.getString(nameIndex) == column) {
                exists = true
                break
            }
        }
    }
    if (!exists) return
    runCatching { execSQL("ALTER TABLE `$table` DROP COLUMN `$column`") }
}

internal fun SupportSQLiteDatabase.hasTable(table: String): Boolean =
    query("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { cursor ->
        cursor.moveToFirst() && cursor.getInt(0) > 0
    }
