package me.rerere.rikkahub.ui.components.richtext

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.st.regex.RegexPlacement
import me.rerere.rikkahub.data.st.regex.RegexScript
import me.rerere.rikkahub.data.st.regex.SubstituteRegex
import me.rerere.rikkahub.data.st.runtime.TavernVariableStore
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StRegexedTextVariablesTest {
    @get:Rule val temp = TemporaryFolder()
    @Before fun start() {
        cleanUp()
        TavernVariableStore.initialize(temp.root.resolve("vars.json"))
    }

    @Test fun loadingVersionZeroInvalidatesTheUninitializedPreview() {
        TavernVariableStore.clearForTest()
        val text = "{{getvar::score}}"
        fun key() = StRegexTextCache.keyOf(text, emptyList(), null, scope, placement, conversationId = chat, formatterRevision = 0L)
        StRegexTextCache.put(key(), text, "missing")
        val file = temp.root.resolve("vars.json")
        file.writeText("""{"global":{},"chats":{"$chat":{"score":7}},"mutationVersion":0}""")
        TavernVariableStore.initialize(file)
        assertEquals(null, StRegexTextCache.get(key(), text))
        assertEquals("7", computePureKotlinRegexedText(text, emptyList(), null, scope, placement, conversationId = chat))
    }

    private val chat = "display-test"
    private val scope = AssistantAffectScope.ASSISTANT
    private val placement = RegexPlacement.AI_OUTPUT

    @After
    fun cleanUp() {
        TavernVariableStore.clearForTest()
        StRegexTextCache.clear()
    }

    @Test
    fun repeatedPreviewAndRenderingOnlyReadChatAndGlobalVariables() = runBlocking {
        TavernVariableStore.macroSet(chat, "score", "7")
        TavernVariableStore.macroSet(null, "score", "12")
        TavernVariableStore.macroSet(chat, "info", """{"name":"local"}""")
        TavernVariableStore.macroSet(null, "info", """["global"]""")
        val local = TavernVariableStore.getChat(chat)
        val global = TavernVariableStore.getGlobal()
        val version = TavernVariableStore.mutationVersion
        val text = "{{setvar::score::99}}{{addglobalvar::score::2}}{{flushvar::score}}{{deleteglobalvar::score}}" +
            "{{setvarkey::info::name::new}}{{setglobalvarindex::info::0::new}}" +
            "{{getvar::score}}/{{getglobalvar::score}}:{{incvar::score}}/{{decglobalvar::score}}:" +
            "{{hasvar::score}}/{{hasglobalvar::score}}:{{getvarkey::info::name}}/{{getglobalvarkey::info::0}}"
        val expected = "7/12:7/12:true/true:local/global"

        repeat(2) {
            assertEquals(expected, computePureKotlinRegexedText(text, emptyList(), null, scope, placement, conversationId = chat))
            assertEquals(expected, computeStRegexedText(text, emptyList(), null, scope, placement, conversationId = chat))
            assertEquals(expected, computeStRegexedTextAsync(text, emptyList(), null, scope, placement, conversationId = chat))
            assertEquals(version, TavernVariableStore.mutationVersion)
            assertEquals(local, TavernVariableStore.getChat(chat))
            assertEquals(global, TavernVariableStore.getGlobal())
        }
    }

    @Test
    fun regexFindTrimAndReplacementCannotWriteThroughShorthandOrNamedMacros() {
        TavernVariableStore.macroSet(chat, "score", "4")
        val version = TavernVariableStore.mutationVersion
        val script = RegexScript(
            findRegex = "/{{.score=9}}(item!)/g",
            substituteRegex = SubstituteRegex.RAW,
            trimStrings = listOf("{{setglobalvar::flag::yes}}!"),
            replaceString = "$1:{{.score++}}/{{.score}}{{\$flag+=1}}{{addvar::score::5}}",
            placement = listOf(placement),
            markdownOnly = true,
        )
        val result = computePureKotlinRegexedText("item! item!", listOf(script), null, scope, placement, conversationId = chat)

        assertEquals("item:4/4 item:4/4", result)
        assertEquals(version, TavernVariableStore.mutationVersion)
        assertFalse(TavernVariableStore.macroHas(null, "flag"))
    }

    @Test
    fun unboundLocalReadsNeverResolveGlobalKeys() {
        TavernVariableStore.macroSet(null, "score", "12")
        val text = "{{getvar::score}}/{{hasvar::score}}/{{getglobalvar::score}}"
        assertEquals("/false/12", computePureKotlinRegexedText(text, emptyList(), null, scope, placement))
    }

    @Test
    fun previewWithoutConversationCannotCreateVariablesOrDeletionMarkers() {
        val version = TavernVariableStore.mutationVersion
        val text = "a{{incvar::missing}}{{decvar::missing}}{{deletevar::missing}}{{incglobalvar::missing}}b"
        assertEquals("ab", computePureKotlinRegexedText(text, emptyList(), null, scope, placement))
        assertEquals(version, TavernVariableStore.mutationVersion)
        assertFalse(TavernVariableStore.macroHas(null, "missing"))
        assertFalse(TavernVariableStore.isDeleted(null, "missing"))
    }
}
