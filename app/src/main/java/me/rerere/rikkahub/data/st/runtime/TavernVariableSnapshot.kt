package me.rerere.rikkahub.data.st.runtime

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A receipt and all effects of its prompt are always part of the same file replacement. */
@Serializable
internal data class TavernVariableSnapshot(
    val version: Int = 1,
    val global: JsonObject,
    val chats: Map<String, JsonObject> = emptyMap(),
    val scoped: Map<String, JsonObject> = emptyMap(),
    val messageVars: Map<String, JsonElement> = emptyMap(),
    val globalInitialized: Boolean = false,
    val initializedChats: Set<String> = emptySet(),
    val deletedGlobalKeys: Set<String> = emptySet(),
    val deletedChatKeys: Map<String, Set<String>> = emptyMap(),
    val mutationVersion: Long = 0,
    val committedTurns: Map<String, Set<String>> = emptyMap(),
    val legacyConflicts: Map<String, JsonObject> = emptyMap(),
) {
    fun encode(): String = codec.encodeToString(serializer(), this)

    companion object {
        private val codec = Json { encodeDefaults = true }

        fun decode(payload: String): TavernVariableSnapshot {
            val root = codec.decodeFromString(serializer(), payload)
            require(root.version in 1..2 && root.mutationVersion in 0 until Long.MAX_VALUE)
            require(root.deletedGlobalKeys.none { it in root.global })
            root.deletedChatKeys.forEach { (id, names) ->
                require(names.none { root.chats[id]?.containsKey(it) == true })
            }
            return root
        }
    }
}

/** A failed rename must never truncate the previous good file. */
internal fun <T> File.withPreparedSnapshot(payload: String, publish: (File) -> T): T {
    parentFile?.mkdirs()
    val temp = File.createTempFile("vars-", ".tmp", parentFile)
    try {
        FileOutputStream(temp).use { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        return publish(temp)
    } finally {
        temp.delete()
    }
}

internal fun File.publishSnapshot(temp: File) {
    Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}
