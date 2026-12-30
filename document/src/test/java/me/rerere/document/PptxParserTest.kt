package me.rerere.document

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PptxParserTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private val namespaces = """
        xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
    """.trimIndent()

    @Test
    fun followsPresentationOrderAndEachSlidesOwnNotesRelationship() {
        val lines = parse(
            "ppt/slides/slide2.xml" to slide("Second"),
            "ppt/slides/slide1.xml" to slide("Orphan"),
            "ppt/slides/slide10.xml" to slide("First"),
            "ppt/slides/slide3.xml" to slide("Third"),
            "ppt/presentation.xml" to """
                <p:presentation $namespaces xmlns:link="$rel">
                    <p:sldIdLst>
                        <p:sldId id="259" link:id="rId5"/>
                        <p:sldId id="256" link:id="rId7"/>
                        <p:sldId id="257" link:id="rId2"/>
                    </p:sldIdLst>
                </p:presentation>
            """,
            "ppt/_rels/presentation.xml.rels" to relationships(
                """
                <Relationship Id="rId7" Type="$rel/slide" Target="slides/slide2.xml"/>
                <Relationship Id="rId2" Type="$rel/slide" Target="slides/slide3.xml"/>
                <Relationship Id="rId5" Type="$rel/slide" Target="/ppt/slides/slide10.xml"/>
                """,
            ),
            "ppt/slides/_rels/slide10.xml.rels" to relationships(
                """
                <Relationship Id="rId1" Type="$rel/slideLayout" Target="../notesSlides/notesSlide1.xml"/>
                <Relationship Id="rId2" Type="$rel/notesSlide" Target="../notesSlides/notesSlide8.xml"/>
                """,
            ),
            "ppt/slides/_rels/slide2.xml.rels" to relationships(
                """<Relationship Id="rId1" Type="$rel/notesSlide" TargetMode="External" Target="../notesSlides/notesSlide2.xml"/>""",
            ),
            "ppt/slides/_rels/slide3.xml.rels" to relationships(
                """<Relationship Id="rId2" Type="$rel/notesSlide" Target="../notesSlides/notesSlide1.xml"/>""",
            ),
            "ppt/notesSlides/notesSlide1.xml" to notes("Third note"),
            "ppt/notesSlides/notesSlide2.xml" to notes("Unlinked"),
            "ppt/notesSlides/notesSlide8.xml" to notes("First note"),
        )

        assertEquals(
            listOf(
                "## Slide 1", "First", "### Speaker Notes", "First note",
                "## Slide 2", "Second",
                "## Slide 3", "Third", "### Speaker Notes", "Third note",
            ),
            lines,
        )
    }

    @Test
    fun brokenNotesRelationshipsPreserveSlideText() {
        val lines = parse(
            "ppt/slides/slide1.xml" to slide("One"),
            "ppt/slides/_rels/slide1.xml.rels" to "<Relationships></broken>",
            "ppt/notesSlides/notesSlide1.xml" to notes("Unlinked"),
        )
        assertEquals(listOf("## Slide 1", "One"), lines)
    }

    @Test
    fun missingPresentationFallsBackToNumericOrderWithoutGuessingNotes() {
        val lines = parse(
            "ppt/slides/slide10.xml" to slide("Ten"),
            "ppt/slides/slide2.xml" to slide("Two"),
            "ppt/notesSlides/notesSlide1.xml" to notes("Unlinked"),
        )
        assertEquals(listOf("## Slide 1", "Two", "## Slide 2", "Ten"), lines)
    }

    private fun parse(vararg parts: Pair<String, String>): List<String> {
        val file = folder.newFile("slides.pptx")
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return PptxParser.parse(file).lines().filter { it.isNotBlank() }
    }

    private fun relationships(content: String) = """
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            $content
        </Relationships>
    """

    private fun slide(text: String) = """
        <p:sld $namespaces><p:cSld><p:spTree>${shape(text)}</p:spTree></p:cSld></p:sld>
    """

    private fun notes(text: String) = """
        <p:notes $namespaces><p:cSld><p:spTree>
            ${shape(text)}
            ${shape("Footer", "ftr")}
        </p:spTree></p:cSld></p:notes>
    """

    private fun shape(text: String, type: String = "body") = """
        <p:sp>
            <p:nvSpPr><p:nvPr><p:ph type="$type"/></p:nvPr></p:nvSpPr>
            <p:txBody><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:txBody>
        </p:sp>
    """
}
