package me.rerere.common.novelai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

data class DecodedNovelAIImage(
    val bytes: ByteArray,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodedNovelAIImage) return false
        return bytes.contentEquals(other.bytes) && mimeType == other.mimeType
    }

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + mimeType.hashCode()
}

object NovelAIResponseDecoder {
    const val MAX_ZIP_DECOMPRESSED_BYTES = 40 * 1024 * 1024 // 40 MB
    private val IMAGE_EXTENSIONS = setOf("png", "webp", "jpg", "jpeg")
    private val json = Json { ignoreUnknownKeys = true }

    fun decodeResponse(bytes: ByteArray): DecodedNovelAIImage {
        require(bytes.isNotEmpty()) { "NovelAI response body is empty" }

        return when {
            isZip(bytes) -> decodeZip(bytes)
            isPng(bytes) -> DecodedNovelAIImage(bytes, "image/png")
            isWebp(bytes) -> DecodedNovelAIImage(bytes, "image/webp")
            isJpeg(bytes) -> DecodedNovelAIImage(bytes, "image/jpeg")
            startsWithJsonObject(bytes) -> decodeJsonImage(bytes)
            else -> throw IllegalStateException(
                "Unsupported NovelAI response format (${bytes.size} bytes, header=${bytes.take(
                    4
                ).joinToString("") { "%02X".format(it) }})"
            )
        }
    }

    fun extractErrorMessage(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "Empty error response"
        val text = bytes.toString(Charsets.UTF_8).trim()
        if (!text.startsWith("{")) {
            return text.take(500).ifBlank { "Unknown NovelAI error" }
        }
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return text.take(500)
        return extractErrorMessageFromJson(obj) ?: text.take(500)
    }

    private fun extractErrorMessageFromJson(obj: JsonObject): String? {
        obj["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        val errorElement = obj["error"]
        if (errorElement is JsonObject) {
            errorElement["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        } else if (errorElement is JsonPrimitive) {
            errorElement.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        }
        obj["detail"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private fun decodeZip(bytes: ByteArray): DecodedNovelAIImage {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var fallbackEntry: Pair<String, ByteArray>? = null
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val entryName = entry.name
                    val entryBytes = readZipEntryCapped(zis, entryName)
                    val ext = entryName.substringAfterLast('.', "").lowercase()
                    if (ext in IMAGE_EXTENSIONS || detectImageMimeType(entryBytes) != null) {
                        val mime = detectImageMimeType(entryBytes) ?: mimeFromExtension(ext) ?: "image/png"
                        return DecodedNovelAIImage(entryBytes, mime)
                    }
                    if (fallbackEntry == null) {
                        fallbackEntry = entryName to entryBytes
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            if (fallbackEntry != null) {
                val (name, data) = fallbackEntry
                val ext = name.substringAfterLast('.', "").lowercase()
                val mime = detectImageMimeType(data) ?: mimeFromExtension(ext) ?: "image/png"
                return DecodedNovelAIImage(data, mime)
            }
        }
        throw IllegalStateException("NovelAI ZIP response contained no image entries")
    }

    private fun readZipEntryCapped(zis: ZipInputStream, entryName: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_ZIP_DECOMPRESSED_BYTES) {
                throw IllegalStateException(
                    "NovelAI ZIP entry '$entryName' exceeds $MAX_ZIP_DECOMPRESSED_BYTES byte decompression limit"
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decodeJsonImage(bytes: ByteArray): DecodedNovelAIImage {
        val text = bytes.toString(Charsets.UTF_8)
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw IllegalStateException("Invalid JSON response from NovelAI: ${it.message}", it) }

        val images = obj["images"] as? JsonArray
        val first = images?.firstOrNull()
        val rawB64 = when (first) {
            is JsonPrimitive -> first.contentOrNull
            is JsonObject -> first["image"]?.jsonPrimitive?.contentOrNull
            else -> null
        }

        if (rawB64.isNullOrBlank()) {
            val errMsg = extractErrorMessageFromJson(obj) ?: "NovelAI JSON response contained no images"
            throw IllegalStateException(errMsg)
        }

        val dataUriMime = if (rawB64.startsWith("data:image/", ignoreCase = true)) {
            rawB64.substringAfter("data:", "").substringBefore(';', "").takeIf { it.isNotBlank() }
        } else {
            null
        }
        val cleanB64 = rawB64.substringAfter("base64,", rawB64).trim()
        val decodedBytes = Base64.decode(cleanB64)
        val mime = detectImageMimeType(decodedBytes) ?: dataUriMime ?: "image/png"
        return DecodedNovelAIImage(decodedBytes, mime)
    }

    fun detectImageMimeType(bytes: ByteArray): String? = when {
        isPng(bytes) -> "image/png"
        isWebp(bytes) -> "image/webp"
        isJpeg(bytes) -> "image/jpeg"
        else -> null
    }

    private fun mimeFromExtension(ext: String): String? = when (ext.lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "jpg", "jpeg" -> "image/jpeg"
        else -> null
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()

    private fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() &&
            bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() &&
            bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() &&
            bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() &&
            bytes[11] == 0x50.toByte()

    private fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()

    private fun startsWithJsonObject(bytes: ByteArray): Boolean {
        for (b in bytes) {
            val ch = b.toInt().toChar()
            if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') continue
            return ch == '{'
        }
        return false
    }
}
