package com.controlx.server

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ServerProxyTest {
    @Test
    fun buildCompletionPayloadDisablesThinkingByDefault() {
        val proxy = NvidiaNimProxy(apiKey = "test-key")
        val payload = proxy.buildCompletionPayload("system", "user")

        assertEquals(NvidiaNimProxy.DEFAULT_MODEL, payload.get("model").asString)
        assertFalse(payload.getAsJsonObject("chat_template_kwargs").get("enable_thinking").asBoolean)
        assertEquals("json_object", payload.getAsJsonObject("response_format").get("type").asString)
    }

    @Test
    fun parseIntentResponseStripsThinkingAndMarkdownFences() {
        val proxy = NvidiaNimProxy(apiKey = "test-key")
        val raw = """
            <think>
            The user wants to draft a text message to Rahul.
            </think>
            ```json
            {"intent":"DRAFT_SMS","thought":"Draft SMS to Rahul","contactQuery":"Rahul","messageText":"I am on my way"}
            ```
        """.trimIndent()

        val result = proxy.parseIntentResponse(raw)

        assertEquals("DRAFT_SMS", result.intent)
        assertEquals("Rahul", result.contactQuery)
        assertEquals("I am on my way", result.messageText)
    }

    @Test
    fun parseAgentPlanResponseHandlesStrictJsonAction() {
        val proxy = NvidiaNimProxy(apiKey = "test-key")
        val raw = """{"thought":"Tap Play","action":"CLICK","targetNodeId":"cx_3","expectedOutcome":"Playback starts"}"""

        val plan = proxy.parseAgentPlanResponse(raw)

        assertEquals("CLICK", plan.action)
        assertEquals("cx_3", plan.targetNodeId)
    }

    @Test
    fun parseIntentResponseSupportsInAppExecutionIntents() {
        val proxy = NvidiaNimProxy(apiKey = "test-key")
        val raw = """{"intent":"WHATSAPP_MESSAGE","thought":"Message Rahul","contactQuery":"Rahul","messageText":"Reached home"}"""

        val result = proxy.parseIntentResponse(raw)

        assertEquals("WHATSAPP_MESSAGE", result.intent)
        assertEquals("Rahul", result.contactQuery)
        assertEquals("Reached home", result.messageText)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseIntentResponseRejectsUnknownIntent() {
        val proxy = NvidiaNimProxy(apiKey = "test-key")
        proxy.parseIntentResponse("""{"intent":"RUN_SHELL","thought":"unsafe"}""")
    }

    @Test
    fun sha256AndConstantTimeCompareWorkConsistently() {
        val hashA = DeviceAuthRepository.sha256Hex("token-1")
        val hashB = DeviceAuthRepository.sha256Hex("token-2")

        assertEquals(64, hashA.length)
        assertNotEquals(hashA, hashB)
        assertTrue(DeviceAuthRepository.constantTimeEquals("abc", "abc"))
        assertFalse(DeviceAuthRepository.constantTimeEquals("abc", "abd"))
    }

    @Test
    fun fromEnvironmentSupportsMultiProviderConfigurationWithoutThinkingOnGemini() {
        val gemini = NvidiaNimProxy.fromEnvironment(mapOf("GEMINI_API_KEY" to "gem-secret"))
        assertEquals("gemini", gemini.providerName)
        assertEquals(NvidiaNimProxy.DEFAULT_GEMINI_MODEL, gemini.model)
        assertTrue(gemini.isConfigured())

        val geminiPayload = gemini.buildCompletionPayload(
            systemPrompt = "sys",
            messages = listOf(
                ConversationMessage("user", "Hi, my name is Vivek"),
                ConversationMessage("assistant", "Hello Vivek!"),
                ConversationMessage("user", "What is my name?"),
            ),
        )
        assertEquals(4, geminiPayload.getAsJsonArray("messages").size())
        assertFalse(geminiPayload.has("chat_template_kwargs"))
    }

    @Test
    fun standaloneStorageRegistersAuthenticatesAndEnforcesQuotasWithoutMysql() {
        val store = StandaloneStorage(dataDirPath = null, defaultDailyQuota = 2, maxPerMinute = 2)
        store.ensureSchema()

        val reg = store.registerNewDevice("device-1", "0.1.80", "Pixel")
        assertTrue(reg != null)
        assertEquals(null, store.registerNewDevice("device-1", "0.1.80", "Pixel"))

        val auth = store.authenticateBearer(reg!!.deviceToken, adminToken = null, claimedDeviceId = "device-1")
        assertTrue(auth is AuthDecision.AuthorizedDevice)
        assertTrue(store.authenticateBearer("wrong-token", null, "device-1") is AuthDecision.Unauthorized)

        assertTrue(store.checkAiQuota("device-1") is QuotaDecision.Allowed)
        store.logAiUsage("device-1", "interpret", "gemini", 20, 100L, "ANSWER_TEXT")
        store.logAiUsage("device-1", "interpret", "gemini", 20, 100L, "ANSWER_TEXT")
        assertTrue(store.checkAiQuota("device-1") is QuotaDecision.Exceeded)

        store.insert(CommandRecord("device-1", "hi", "overlay", "executed", "Hello", 50L))
        store.replace("device-1", listOf(AppInventoryRecord("com.whatsapp", "WhatsApp")))
    }
}
