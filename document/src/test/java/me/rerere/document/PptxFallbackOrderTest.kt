package me.rerere.document

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PptxFallbackOrderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun readsNumberedSlidesInNumericOrderWhenZipEntriesAreOutOfOrder() {
        val file = temp.newFile("slides.pptx")
        ZipOutputStream(file.outputStream()).use { zip ->
            for (number in listOf(10, 2, 1)) {
                zip.putNextEntry(ZipEntry("ppt/slides/slide$number.xml"))
                zip.write("""<sld><sp><p><r><t>slide-$number</t></r></p></sp></sld>""".toByteArray())
                zip.closeEntry()
            }
        }

        assertEquals(
            listOf("slide-1", "slide-2", "slide-10"),
            PptxParser.parse(file).lineSequence().filter { it.startsWith("slide-") }.toList(),
        )
    }
}
