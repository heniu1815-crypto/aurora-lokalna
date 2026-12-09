package dev.nanochat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudChatProtocolTest {
    @Test fun onlyExplicitTextAndFixedInstructionLeaveDevice() {
        val raw = CloudChatProtocol.request(CloudTextProvider.NANOGPT, "qwen/test", "Własny tekst ze znakiem \"",
            512, false)
        val r = JSONObject(raw)
        assertEquals(setOf("model", "max_completion_tokens", "stream", "messages"), r.keys().asSequence().toSet())
        assertFalse(r.getBoolean("stream"))
        assertEquals(512, r.getInt("max_completion_tokens"))
        assertEquals(2, r.getJSONArray("messages").length())
        assertEquals("Własny tekst ze znakiem \"", r.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals("api.nano-gpt.com", CloudTextProvider.NANOGPT.host)
    }

    @Test fun openRouterRequiresParametersAndDisablesFallbackRouting() {
        val r = JSONObject(CloudChatProtocol.request(CloudTextProvider.OPENROUTER, "qwen/test", "Test", 512, true))
        val provider = r.getJSONObject("provider")
        assertTrue(provider.getBoolean("require_parameters"))
        assertFalse(provider.getBoolean("allow_fallbacks"))
        assertEquals("deny", provider.getString("data_collection"))
        assertTrue(provider.getBoolean("zdr"))
        assertFalse(r.has("tools"))
    }

    @Test fun rejectsRoutingAliasesAndHeaderControls() {
        for (name in listOf("https://openrouter.ai/x\n", "openrouter/auto", "openrouter/free", "qwen/test:online", "presets/work", "@preset/test"))
            assertFalse(name, CloudChatProtocol.validModel(name))
        assertTrue(CloudChatProtocol.validModel("deepseek/deepseek-r1:free"))
        assertFalse(CloudChatProtocol.validKey("first\r\nAuthorization"))
    }

    @Test fun parsesTextAndExplicitTokenLimit() {
        val r = CloudChatProtocol.response("""{"choices":[{"finish_reason":"length","message":{"content":"Dzień dobry"}}],"usage":{"total_tokens":315}}""")
        assertEquals("Dzień dobry", r.text)
        assertTrue(r.truncated)
        assertEquals(315, r.tokens)
    }

    @Test fun rejectsErrorToolAndMediaResponses() {
        listOf(
            """{"error":{"message":"private"},"choices":[]}""",
            """{"choices":[{"finish_reason":"stop","message":{"content":"text","tool_calls":[]}}]}""",
            """{"choices":[{"finish_reason":"stop","message":{"content":[{"type":"image"}]}}]}""",
        ).forEach { assertTrue(runCatching { CloudChatProtocol.response(it) }.isFailure) }
        assertFalse(CloudChatProtocol.httpError(429).isBlank())
    }

    @Test fun smallLocalContextNeverLosesAllInputBudget() {
        assertEquals(256, chooseLocalOutputTokens(1024, 1536))
        assertEquals(512, chooseLocalOutputTokens(2048, 1536))
        assertEquals(768, chooseLocalOutputTokens(4096, 768))
        assertTrue(runCatching { chooseLocalOutputTokens(256, 1536) }.isFailure)
    }

    @Test fun englishChangesOnlyTheSystemInstructions() {
        val content = "A synthetic request in any language."
        val baseline = JSONObject(CloudChatProtocol.request(CloudTextProvider.NANOGPT, "qwen/test", content, 512, false))
        val english = JSONObject(CloudChatProtocol.request(CloudTextProvider.NANOGPT, "qwen/test", content, 512, false, english = true))
        val baseMessages = baseline.getJSONArray("messages")
        val englishMessages = english.getJSONArray("messages")
        assertTrue(baseMessages.getJSONObject(0).getString("content").contains("po polsku"))
        assertTrue(englishMessages.getJSONObject(0).getString("content").contains("English by default"))
        assertEquals(baseMessages.getJSONObject(1).toString(), englishMessages.getJSONObject(1).toString())
        assertFalse(english.has("tools"))
    }
}
