package me.rerere.common.novelai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
class NovelAIResponseDecoderTest {

    private val samplePng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    )
    private val sampleWebp = byteArrayOf(
        0x52, 0x49, 0x46, 0x46, 0x12, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50, 0x56, 0x50
    )
    private val sampleJpeg = byteArrayOf(
        0xFF.toByte(),
        0xD8.toByte(),
        0xFF.toByte(),
        0xE0.toByte(),
        0x00,
        0x10
    )

    @Test
    fun decodesZipContainingImageEntry() {
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("output/"))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("output/image_0.png"))
                zos.write(samplePng)
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val decoded = NovelAIResponseDecoder.decodeResponse(zipBytes)
        assertEquals("image/png", decoded.mimeType)
        assertArrayEquals(samplePng, decoded.bytes)
    }

    @Test
    fun decodesRawPngWebpAndJpegByMagicBytes() {
        val png = NovelAIResponseDecoder.decodeResponse(samplePng)
        assertEquals("image/png", png.mimeType)
        assertArrayEquals(samplePng, png.bytes)

        val webp = NovelAIResponseDecoder.decodeResponse(sampleWebp)
        assertEquals("image/webp", webp.mimeType)
        assertArrayEquals(sampleWebp, webp.bytes)

        val jpeg = NovelAIResponseDecoder.decodeResponse(sampleJpeg)
        assertEquals("image/jpeg", jpeg.mimeType)
        assertArrayEquals(sampleJpeg, jpeg.bytes)
    }

    @Test
    fun decodesJsonImagesArrayFormatsAndExtractsErrors() {
        val b64Png = Base64.encode(samplePng)
        val jsonStringEntry = "  \n { \"images\": [\"$b64Png\"] }".toByteArray(Charsets.UTF_8)
        val decoded1 = NovelAIResponseDecoder.decodeResponse(jsonStringEntry)
        assertEquals("image/png", decoded1.mimeType)
        assertArrayEquals(samplePng, decoded1.bytes)

        val b64Webp = Base64.encode(sampleWebp)
        val jsonObjectEntry = """{"images":[{"image":"data:image/webp;base64,$b64Webp"}]}""".toByteArray(Charsets.UTF_8)
        val decoded2 = NovelAIResponseDecoder.decodeResponse(jsonObjectEntry)
        assertEquals("image/webp", decoded2.mimeType)
        assertArrayEquals(sampleWebp, decoded2.bytes)

        assertEquals(
            "Concurrent generation is locked",
            NovelAIResponseDecoder.extractErrorMessage(
                """{"statusCode":429,"message":"Concurrent generation is locked"}""".toByteArray()
            ),
        )
        assertEquals(
            "Invalid token",
            NovelAIResponseDecoder.extractErrorMessage("""{"error":{"message":"Invalid token"}}""".toByteArray()),
        )
        assertEquals(
            "Not enough Anlas",
            NovelAIResponseDecoder.extractErrorMessage("""{"detail":"Not enough Anlas"}""".toByteArray()),
        )
    }

    @Test
    fun zipDecompressionCapRejectsOversizedEntry() {
        val oversizedZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("bomb.png"))
                val chunk = ByteArray(1024 * 1024)
                repeat(41) {
                    zos.write(chunk)
                }
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        assertThrows(IllegalStateException::class.java) {
            NovelAIResponseDecoder.decodeResponse(oversizedZip)
        }
    }
}
