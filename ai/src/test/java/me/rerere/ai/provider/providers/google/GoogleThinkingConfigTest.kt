package me.rerere.ai.provider.providers.google

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleThinkingConfigTest {
    @Test
    fun `OFF and forced disable suppress summaries even when the model requires thinking`() {
        val provider = GoogleProvider(OkHttpClient())
        val buildBody = GoogleProvider::class.java.getDeclaredMethod(
            "buildCompletionRequestBody", List::class.java, TextGenerationParams::class.java,
        ).apply { isAccessible = true }
        for (id in listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-3-pro-preview")) {
            val model = Model(modelId = id, abilities = listOf(ModelAbility.REASONING))
            fun config(level: ReasoningLevel, disabled: Boolean = false): JsonObject {
                val params = TextGenerationParams(model, reasoningLevel = level, disableReasoning = disabled)
                val body = buildBody.invoke(provider, listOf(UIMessage.user("hello")), params) as JsonObject
                return body.getValue("generationConfig").jsonObject.getValue("thinkingConfig").jsonObject
            }
            assertEquals(id, JsonPrimitive(false), config(ReasoningLevel.OFF)["includeThoughts"])
            assertEquals(id, JsonPrimitive(false), config(ReasoningLevel.HIGH, true)["includeThoughts"])
            assertEquals(id, JsonPrimitive(true), config(ReasoningLevel.AUTO)["includeThoughts"])
        }
    }
}
