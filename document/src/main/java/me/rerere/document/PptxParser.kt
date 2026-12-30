package me.rerere.document

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

private data class SlideContent(
    val slideNumber: Int,
    val content: String,
    val notes: String = ""
)

object PptxParser {
    private const val PRESENTATION = "ppt/presentation.xml"
    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val STRICT_REL_NS = "http://purl.oclc.org/ooxml/officeDocument/relationships"

    fun parse(file: File): String {
        return try {
            ZipFile(file).use { zipFile ->
                val slides = mutableListOf<SlideContent>()

                val slideEntries = orderedSlides(zipFile)

                if (slideEntries.isEmpty()) {
                    return "No slides found in PPTX file"
                }

                // Parse each slide
                slideEntries.forEachIndexed { index, entry ->
                    val slideNumber = index + 1
                    val slideContent = zipFile.getInputStream(entry).use { stream ->
                        parseSlideXml(stream)
                    }

                    slides.add(SlideContent(slideNumber, slideContent, readNotes(zipFile, entry)))
                }

                // Format output
                formatOutput(slides)
            }
        } catch (e: Exception) {
            "Error parsing PPTX file: ${e.message}"
        }
    }

    private fun orderedSlides(zip: ZipFile): List<ZipEntry> {
        val presentation = zip.getEntry(PRESENTATION)
        val targets = relationships(zip, PRESENTATION, "slide")
        if (presentation == null || targets == null) {
            // Recover numbered parts only when the presentation metadata is unavailable.
            val slidePath = Regex("ppt/slides/slide(\\d+)\\.xml")
            return zip.entries().asSequence().mapNotNull { entry ->
                val number = slidePath.matchEntire(entry.name)?.groupValues?.get(1)?.toLongOrNull()
                number?.let { it to entry }
            }.sortedBy { it.first }.map { it.second }.toList()
        }

        val slides = mutableListOf<ZipEntry>()
        zip.getInputStream(presentation).use { input ->
            val parser = xmlParser(input)
            var inSlideList = false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.depth == 2 && parser.name == "sldIdLst") {
                    inSlideList = parser.eventType == XmlPullParser.START_TAG
                } else if (inSlideList && parser.depth == 3 && parser.eventType == XmlPullParser.START_TAG &&
                    parser.name == "sldId"
                ) {
                    // The unqualified id is a numeric slide ID, distinct from r:id.
                    val id = parser.getAttributeValue(REL_NS, "id")
                        ?: parser.getAttributeValue(STRICT_REL_NS, "id")
                    targets[id]?.let { slides.add(it) }
                }
            }
        }
        return slides
    }

    private fun relationships(zip: ZipFile, source: String, type: String): Map<String, ZipEntry>? {
        val directory = source.substringBeforeLast('/', "")
        val fileName = source.substringAfterLast('/')
        val path = "$directory/_rels/$fileName.rels".removePrefix("/")
        val entry = zip.getEntry(path) ?: return null
        val base = URI.create("/$source")
        val targets = mutableMapOf<String, ZipEntry>()
        zip.getInputStream(entry).use { input ->
            val parser = xmlParser(input)
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "Relationship") continue
                val relation = parser.getAttributeValue(null, "Type")
                if (relation != "$REL_NS/$type" && relation != "$STRICT_REL_NS/$type") continue
                if (parser.getAttributeValue(null, "TargetMode") == "External") continue
                val id = parser.getAttributeValue(null, "Id") ?: continue
                val target = parser.getAttributeValue(null, "Target") ?: continue
                val uri = try {
                    base.resolve(target).normalize()
                } catch (_: IllegalArgumentException) {
                    continue
                }
                if (uri.isAbsolute || uri.rawAuthority != null || uri.rawPath.startsWith("/../")) continue
                zip.getEntry(uri.rawPath.removePrefix("/"))?.let { targets[id] = it }
            }
        }
        return targets
    }

    private fun xmlParser(input: InputStream): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newPullParser().apply { setInput(input, "UTF-8") }
    }

    private fun formatOutput(slides: List<SlideContent>): String {
        val result = StringBuilder()

        slides.forEach { slide ->
            result.append("## Slide ${slide.slideNumber}\n\n")
            result.append(slide.content)

            if (slide.notes.isNotBlank()) {
                result.append("\n### Speaker Notes\n\n")
                result.append(slide.notes)
            }

            result.append("\n")
        }

        return result.toString().trim()
    }

    private fun parseSlideXml(inputStream: InputStream): String {
        return try {
            val parser = xmlParser(inputStream)

            val result = StringBuilder()

            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "sp" -> processShape(parser, result)  // Text box/shape
                            "graphicFrame" -> processGraphicFrame(parser, result)  // Table
                        }
                    }
                }
                parser.next()
            }

            result.toString()
        } catch (e: Exception) {
            "Error parsing slide XML: ${e.message}\n"
        }
    }

    private fun processShape(parser: XmlPullParser, result: StringBuilder) {
        val shapeStartDepth = parser.depth
        val textContent = StringBuilder()
        var hasBullet = false
        var bulletLevel = 0
        var isNumbered = false

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "p" -> {
                            // Start of paragraph - check for bullet/numbering
                            val paragraphInfo = processParagraph(parser, textContent)
                            hasBullet = paragraphInfo.first
                            bulletLevel = paragraphInfo.second
                            isNumbered = paragraphInfo.third
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "sp" && parser.depth == shapeStartDepth) {
                        break
                    }
                }
            }
        }

        val text = textContent.toString().trim()
        if (text.isNotBlank()) {
            result.append(text)
            result.append("\n\n")
        }
    }

    private fun processParagraph(parser: XmlPullParser, result: StringBuilder): Triple<Boolean, Int, Boolean> {
        val paragraphStartDepth = parser.depth
        val paragraphText = StringBuilder()
        var hasBullet = false
        var bulletLevel = 0
        var isNumbered = false

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "pPr" -> {
                            // Paragraph properties - check for bullets
                            val bulletInfo = extractBulletInfo(parser)
                            hasBullet = bulletInfo.first
                            bulletLevel = bulletInfo.second
                            isNumbered = bulletInfo.third
                        }

                        "r" -> {
                            // Text run
                            extractTextRun(parser, paragraphText)
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "p" && parser.depth == paragraphStartDepth) {
                        break
                    }
                }
            }
        }

        val text = paragraphText.toString().trim()
        if (text.isNotBlank()) {
            if (hasBullet) {
                val indent = "  ".repeat(bulletLevel)
                val marker = if (isNumbered) "1. " else "- "
                result.append("$indent$marker$text\n")
            } else {
                result.append("$text\n")
            }
        }

        return Triple(hasBullet, bulletLevel, isNumbered)
    }

    private fun extractBulletInfo(parser: XmlPullParser): Triple<Boolean, Int, Boolean> {
        val pPrStartDepth = parser.depth
        var hasBullet = false
        var level = 0
        var isNumbered = false

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "buChar" -> {
                            hasBullet = true
                            isNumbered = false
                        }

                        "buAutoNum" -> {
                            hasBullet = true
                            isNumbered = true
                        }

                        "lvl" -> {
                            parser.getAttributeValue(null, "val")?.let {
                                level = it.toIntOrNull() ?: 0
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "pPr" && parser.depth == pPrStartDepth) {
                        break
                    }
                }
            }
        }

        return Triple(hasBullet, level, isNumbered)
    }

    private fun extractTextRun(parser: XmlPullParser, result: StringBuilder) {
        val runStartDepth = parser.depth

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "t") {
                        parser.next()
                        if (parser.eventType == XmlPullParser.TEXT) {
                            result.append(parser.text ?: "")
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "r" && parser.depth == runStartDepth) {
                        break
                    }
                }
            }
        }
    }

    private fun processGraphicFrame(parser: XmlPullParser, result: StringBuilder) {
        val frameStartDepth = parser.depth

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "tbl") {
                        processTable(parser, result)
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "graphicFrame" && parser.depth == frameStartDepth) {
                        break
                    }
                }
            }
        }
    }

    private fun processTable(parser: XmlPullParser, result: StringBuilder) {
        val tableStartDepth = parser.depth
        val rows = mutableListOf<List<String>>()

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "tr") {
                        val cells = extractTableRow(parser)
                        if (cells.isNotEmpty()) {
                            rows.add(cells)
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "tbl" && parser.depth == tableStartDepth) {
                        break
                    }
                }
            }
        }

        // Convert to markdown table
        if (rows.isNotEmpty()) {
            val maxCols = rows.maxOfOrNull { it.size } ?: 0

            for ((index, row) in rows.withIndex()) {
                result.append("| ")
                for (colIndex in 0 until maxCols) {
                    val cellContent = if (colIndex < row.size) row[colIndex] else ""
                    result.append("$cellContent | ")
                }
                result.append("\n")

                // Add separator after first row (header)
                if (index == 0) {
                    result.append("| ")
                    repeat(maxCols) {
                        result.append("--- | ")
                    }
                    result.append("\n")
                }
            }
            result.append("\n")
        }
    }

    private fun extractTableRow(parser: XmlPullParser): List<String> {
        val rowStartDepth = parser.depth
        val cells = mutableListOf<String>()

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "tc") {
                        val cellText = extractTableCell(parser)
                        cells.add(cellText)
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "tr" && parser.depth == rowStartDepth) {
                        break
                    }
                }
            }
        }

        return cells
    }

    private fun extractTableCell(parser: XmlPullParser): String {
        val cellStartDepth = parser.depth
        val result = StringBuilder()

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "t") {
                        parser.next()
                        if (parser.eventType == XmlPullParser.TEXT) {
                            if (result.isNotEmpty()) {
                                result.append(" ")
                            }
                            result.append(parser.text ?: "")
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "tc" && parser.depth == cellStartDepth) {
                        break
                    }
                }
            }
        }

        return result.toString().trim()
    }

    private fun readNotes(zip: ZipFile, slide: ZipEntry): String {
        return try {
            val notes = relationships(zip, slide.name, "notesSlide")?.values?.firstOrNull() ?: return ""
            zip.getInputStream(notes).use { input ->
                val parser = xmlParser(input)
                val result = StringBuilder()
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType != XmlPullParser.START_TAG || parser.name != "sp") continue
                    val shapeDepth = parser.depth
                    if (isNotesTextShape(parser)) {
                        extractShapeText(parser, result, shapeDepth)
                    }
                }
                result.toString().trim()
            }
        } catch (_: Exception) {
            // Broken optional notes or relationships must not discard the slide text.
            ""
        }
    }

    private fun isNotesTextShape(parser: XmlPullParser): Boolean {
        // Notes text typically has ph type="body"
        val currentDepth = parser.depth

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "ph") {
                        val type = parser.getAttributeValue(null, "type")
                        return type == "body"
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.depth <= currentDepth) {
                        return false
                    }
                }
            }
        }
        return false
    }

    private fun extractShapeText(parser: XmlPullParser, result: StringBuilder, shapeStartDepth: Int) {
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "t") {
                        parser.next()
                        if (parser.eventType == XmlPullParser.TEXT) {
                            result.append(parser.text ?: "")
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "sp" && parser.depth == shapeStartDepth) {
                        break
                    }
                    if (parser.name == "p") {
                        result.append("\n")
                    }
                }
            }
        }
    }
}
