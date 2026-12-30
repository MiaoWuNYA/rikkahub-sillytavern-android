package me.rerere.rikkahub.ui.pages.chat

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class WebCardSharedTest {
    private val script = "<script>window.ready = true</script>"
    private val body = "<div>状态</div>$script"
    private val doc = "<!DOCTYPE html><html><head><style>div{color:red}</style>$script</head><body>$body</body></html>"

    private fun assertTextOnly(source: String) {
        val block = webCardBlocks(source).single().jsonObject
        assertEquals(source, setOf("type", "text"), block.keys)
        assertEquals("text", block.getValue("type").jsonPrimitive.content)
    }

    @Test
    fun truncatedSourceCannotPromoteAnAlreadyClosedScript() {
        for (source in listOf(
            doc.removeSuffix("</html>"),
            "<div class='outer'><section>$body</section>",
            "<main>$body</main><script src='partial'",
            "<main>$body</main><script>unfinished()",
        )) {
            assertTextOnly(source)
            assertTextOnly("```html\n$source\n```")
            assertTextOnly(source.replace("<", "&lt;").replace(">", "&gt;"))
        }
    }

    @Test
    fun onlyMatchingHtmlFencesPromoteCards() {
        assertTextOnly("```html\n$doc")
        assertTextOnly("````html\n$doc\n```")
        assertTextOnly("~~~html\n$doc\n```")
        assertTextOnly("```js\n$doc\n```")
        assertTextOnly("<script>\n```html\n$doc\n```")
        val sample = "~~~kotlin\n$doc\n~~~"
        assertEquals(sample, webCardBlocks(sample).single().jsonObject.getValue("text").jsonPrimitive.content)
    }

    @Test
    fun completeDocumentsKeepHeadBodyAndStyle() {
        for (source in listOf(doc, "```\n$doc\n```", doc.replace("<", "&lt;").replace(">", "&gt;"))) {
            val block = webCardBlocks(source).single().jsonObject
            assertEquals("card", block.getValue("type").jsonPrimitive.content)
            assertEquals(script, block.getValue("head").jsonPrimitive.content)
            assertEquals(body, block.getValue("html").jsonPrimitive.content)
            assertEquals("div{color:red}", block.getValue("style").jsonPrimitive.content)
        }
    }

    @Test
    fun independentFencesKeepProseAndNestedCardContent() {
        val panel = "<main>\n```yaml\nx: 1\n```\n$body</main>"
        val blocks = webCardBlocks("前文 <TARGET>\n~~~htm\n$panel\n~~~\n后文", "main{color:blue}")
        assertEquals(listOf("text", "card", "text"), blocks.map { it.jsonObject.getValue("type").jsonPrimitive.content })
        assertEquals(panel, blocks[1].jsonObject.getValue("html").jsonPrimitive.content)
        assertEquals("main{color:blue}", blocks[1].jsonObject.getValue("style").jsonPrimitive.content)
    }

    @Test
    fun nestedContainersAreNotCutAtTheFirstClosingTag() {
        val panel = "<div>$body</div>"
        assertEquals(panel, webCardBlocks(panel).single().jsonObject.getValue("html").jsonPrimitive.content)
    }
}
