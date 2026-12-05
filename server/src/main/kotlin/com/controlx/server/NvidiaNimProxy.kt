package com.controlx.server

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

enum class AiProvider(val id: String, val displayName: String) {
    NVIDIA("nvidia", "NVIDIA NIM"),
    GEMINI("gemini", "Google Gemini"),
    OPENAI_COMPATIBLE("openai", "OpenAI Compatible"),
}

data class InstalledAppSummary(
    val packageName: String,
    val label: String,
)

data class DeviceCapabilitiesPayload(
    val contactsGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val deviceAdminActive: Boolean = false,
    val cameraAvailable: Boolean = true,
)

data class ChatTurnPayload(
    val role: String,
    val content: String,
)

data class ChatRequest(
    val deviceId: String,
    val message: String,
    val history: List<ChatTurnPayload> = emptyList(),
    val installedApps: List<InstalledAppSummary> = emptyList(),
    val capabilities: DeviceCapabilitiesPayload = DeviceCapabilitiesPayload(),
)

data class ChatResponse(
    val reply: String,
    val model: String,
    val provider: String,
)

data class IntentInterpretRequest(
    val deviceId: String,
    val command: String,
    val capabilities: DeviceCapabilitiesPayload = DeviceCapabilitiesPayload(),
    val installedApps: List<InstalledAppSummary> = emptyList(),
    val previousQuestion: String? = null,
    val previousAnswer: String? = null,
    val history: List<ChatTurnPayload> = emptyList(),
)

data class InterpretedIntentResponse(
    val intent: String,
    val thought: String = "",
    val appPackage: String? = null,
    val appName: String? = null,
    val contactQuery: String? = null,
    val messageText: String? = null,
    val emailSubject: String? = null,
    val calendarTitle: String? = null,
    val mediaQuery: String? = null,
    val mediaPlatform: String? = null,
    val searchQuery: String? = null,
    val navigate: Boolean? = null,
    val cameraVideo: Boolean? = null,
    val alarmHour: Int? = null,
    val alarmMinute: Int? = null,
    val timerSeconds: Int? = null,
    val torchEnabled: Boolean? = null,
    val volumeStream: String? = null,
    val volumePercent: Int? = null,
    val volumeDirection: String? = null,
    val settingsTarget: String? = null,
    val answerText: String? = null,
    val agentGoal: String? = null,
)

data class SnapshotNodePayload(
    val id: String,
    val className: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val viewIdResourceName: String? = null,
    val bounds: List<Int> = emptyList(),
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isScrollable: Boolean = false,
    val isSensitive: Boolean = false,
)

data class SnapshotPayload(
    val packageName: String = "",
    val activityName: String? = null,
    val nodes: List<SnapshotNodePayload> = emptyList(),
)

data class ActionHistoryPayload(
    val action: String,
    val targetNodeId: String? = null,
    val screenFingerprint: String = "",
)

data class AgentPlanRequest(
    val deviceId: String,
    val goal: String,
    val snapshot: SnapshotPayload,
    val history: List<ActionHistoryPayload> = emptyList(),
)

data class AgentPlanResponse(
    val thought: String,
    val action: String,
    val targetNodeId: String? = null,
    val coordinates: List<Float>? = null,
    val textInput: String? = null,
    val scrollDirection: String? = null,
    val systemCommand: String? = null,
    val expectedOutcome: String = "",
)

class NvidiaNimProxy(
    private val apiKey: String?,
    val model: String = DEFAULT_MODEL,
    private val endpointUrl: String = CHAT_COMPLETIONS_URL,
    val provider: AiProvider = AiProvider.NVIDIA,
) {
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    private val gson = Gson()

    fun isConfigured(): Boolean = !apiKey.isNullOrBlank()

    fun chat(request: ChatRequest): ChatResponse {
        val systemPrompt = """
            You are Control X, a warm, helpful, intelligent AI voice and chat assistant for Android.
            Respond naturally like a sharp conversational chatbot (concise, well-structured, accurate, and friendly).
            Remember context from the conversation history accurately.
            If the user asks you to perform an on-device task (opening an app, calling, messaging, setting alarms/timers, navigating), either answer helpfully or mention briefly that they can say or tap the command (e.g., "Open WhatsApp and say hi" or "Set a timer for 5 minutes").
            Do NOT emit raw JSON or <think> tags; answer directly in clean text suitable for reading in chat or speaking aloud.
            Refuse requests asking for passwords, PINs, OTPs, CVVs, or unauthorized payments.
        """.trimIndent()

        val cleanedHistory = normalizeHistory(request.history, maxTurns = 16)
        val raw = callChatCompletions(
            systemPrompt = systemPrompt,
            userPrompt = request.message.trim(),
            history = cleanedHistory,
            expectJson = false,
            temperature = 0.65,
            maxTokens = 1024,
        )
        val cleanReply = raw.replace(THINK_BLOCK_REGEX, "").trim()
            .ifBlank { "I didn't get a response. Please try asking again." }
        return ChatResponse(
            reply = cleanReply,
            model = model,
            provider = provider.id,
        )
    }

    fun interpretIntent(request: IntentInterpretRequest): InterpretedIntentResponse {
        val appsJson = JsonArray().apply {
            request.installedApps.take(150).forEach { app ->
                add(
                    JsonObject().apply {
                        addProperty("packageName", app.packageName.take(160))
                        addProperty("label", app.label.take(80))
                    },
                )
            }
        }
        val systemPrompt = """
            You are Control X, an Android device assistant and natural conversational voice chatbot running securely on the backend.
            Return ONE valid JSON object only (no markdown fences, no thinking tags) with keys:
            intent, thought, appPackage, appName, contactQuery, messageText, emailSubject, calendarTitle,
            mediaQuery, mediaPlatform, searchQuery, navigate, cameraVideo, alarmHour, alarmMinute,
            timerSeconds, torchEnabled, volumeStream, volumePercent, volumeDirection, settingsTarget,
            answerText, agentGoal.

            Allowed intent values:
            OPEN_APP, DIAL_CONTACT, DRAFT_SMS, WHATSAPP_MESSAGE, DRAFT_EMAIL, IN_APP_SEARCH,
            MAPS_ACTION, OPEN_CAMERA, CREATE_CALENDAR_EVENT, PLAY_MEDIA, WEB_SEARCH,
            SET_ALARM, SET_TIMER, TOGGLE_TORCH, SET_VOLUME, OPEN_SETTINGS, LOCK_SCREEN,
            ANSWER_TEXT, NEEDS_SCREEN_AGENT, BLOCKED.

            Rules:
            - Match apps ONLY from installedApps when picking appPackage/appName.
            - Use WHATSAPP_MESSAGE when user wants to message/send text on WhatsApp (populate contactQuery & messageText).
            - Use IN_APP_SEARCH when user wants to search inside a specific installed app (e.g., Amazon, Flipkart, YouTube, Telegram, Settings, Chrome; populate appPackage/appName & searchQuery).
            - Use MAPS_ACTION for maps search or turn-by-turn directions (searchQuery + navigate true/false).
            - Use DRAFT_EMAIL for composing email (contactQuery + emailSubject + messageText).
            - Use OPEN_CAMERA for taking photos or recording video (cameraVideo true/false).
            - Use CREATE_CALENDAR_EVENT for scheduling/adding reminders or calendar events (calendarTitle + messageText).
            - Use DIAL_CONTACT for calling; use DRAFT_SMS for SMS/text message outside WhatsApp.
            - Use OPEN_SETTINGS with settingsTarget in (wifi, bluetooth, display, hotspot, dnd, notifications, accessibility).
            - Use ANSWER_TEXT for general knowledge, math, brainstorming, advice, coding help, explanations, or natural chatbot conversation. Make answerText friendly, natural, and concise for speech/chat.
            - Use conversation history, previousQuestion, and previousAnswer as context for follow-up questions answered with ANSWER_TEXT. Never invent device actions from prior turns.
            - Use NEEDS_SCREEN_AGENT ONLY if the task genuinely requires clicking/typing/scrolling inside an app's UI beyond deep links (set appPackage/appName if opening an app first + clear agentGoal).
            - Use BLOCKED immediately for passwords, PINs, OTPs, CVVs, banking, UPI payments, transfers, purchases, or wiping data.
        """.trimIndent()
        val combinedHistory = buildList {
            if (!request.previousQuestion.isNullOrBlank()) {
                add(ChatTurnPayload("user", request.previousQuestion.take(500)))
            }
            if (!request.previousAnswer.isNullOrBlank()) {
                add(ChatTurnPayload("assistant", request.previousAnswer.take(1500)))
            }
            addAll(request.history)
        }
        val userPayload = gson.toJson(
            JsonObject().apply {
                addProperty("command", request.command)
                addProperty("previousQuestion", request.previousQuestion?.take(500))
                addProperty("previousAnswer", request.previousAnswer?.take(1500))
                add("capabilities", gson.toJsonTree(request.capabilities))
                add("installedApps", appsJson)
            },
        )
        val content = callChatCompletions(
            systemPrompt = systemPrompt,
            userPrompt = userPayload,
            history = normalizeHistory(combinedHistory, maxTurns = 8),
            expectJson = true,
            temperature = 0.25,
            maxTokens = 640,
        )
        return parseIntentResponse(content)
    }

    fun planReActStep(request: AgentPlanRequest): AgentPlanResponse {
        val systemPrompt = """
            You control Android through one atomic action.
            Return ONE valid JSON object only (no markdown fences, no thinking tags) with keys:
            thought, action, targetNodeId, coordinates, textInput, scrollDirection, systemCommand, expectedOutcome.
            action must be one of CLICK, TYPE, SCROLL, SYSTEM_ACTION, FINISH, FAIL.
            targetNodeId must be null or exactly one of the node_id values in the snapshot.
            Never target sensitive nodes or invent coordinates outside the screen.
            Never provide passwords, PINs, OTPs, CVVs, or financial/destructive actions.
        """.trimIndent()
        val nodesArray = JsonArray().apply {
            request.snapshot.nodes.take(180).forEach { node ->
                add(
                    JsonObject().apply {
                        addProperty("node_id", node.id)
                        addProperty("className", node.className)
                        addProperty("text", node.text)
                        addProperty("contentDescription", node.contentDescription)
                        addProperty("viewIdResourceName", node.viewIdResourceName)
                        add("bounds", gson.toJsonTree(node.bounds))
                        addProperty("isClickable", node.isClickable)
                        addProperty("isEditable", node.isEditable)
                        addProperty("isScrollable", node.isScrollable)
                        addProperty("isSensitive", node.isSensitive)
                    },
                )
            }
        }
        val userPayload = gson.toJson(
            JsonObject().apply {
                addProperty("goal", request.goal)
                addProperty("packageName", request.snapshot.packageName)
                addProperty("activityName", request.snapshot.activityName)
                add("nodes", nodesArray)
                add("history", gson.toJsonTree(request.history))
            },
        )
        val content = callChatCompletions(
            systemPrompt = systemPrompt,
            userPrompt = userPayload,
            history = emptyList(),
            expectJson = true,
            temperature = 0.2,
            maxTokens = 512,
        )
        return parseAgentPlanResponse(content)
    }

    private fun normalizeHistory(
        history: List<ChatTurnPayload>,
        maxTurns: Int,
    ): List<ChatTurnPayload> =
        history
            .mapNotNull { turn ->
                val role = turn.role.trim().lowercase()
                val text = turn.content.trim().take(1500)
                if (text.isNotEmpty() && (role == "user" || role == "assistant")) {
                    ChatTurnPayload(role, text)
                } else {
                    null
                }
            }
            .takeLast(maxTurns)

    private fun callChatCompletions(
        systemPrompt: String,
        userPrompt: String,
        history: List<ChatTurnPayload>,
        expectJson: Boolean,
        temperature: Double,
        maxTokens: Int,
    ): String {
        val key = apiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Backend AI key (NVIDIA_API_KEY / GEMINI_API_KEY) is not configured.")

        if (provider == AiProvider.GEMINI && endpointUrl.contains(":generateContent")) {
            val geminiPayload = buildGeminiNativePayload(
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                history = history,
                expectJson = expectJson,
                temperature = temperature,
                maxTokens = maxTokens,
            )
            val response = postGeminiNative(key, geminiPayload)
            return handleGeminiNativeResponse(response)
        }

        val primary = buildCompletionPayload(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            includeResponseFormat = expectJson,
            history = history,
            temperature = temperature,
            maxTokens = maxTokens,
        )
        val response = postJson(key, primary)
        if (expectJson && response.statusCode() in setOf(400, 422)) {
            val fallback = buildCompletionPayload(
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                includeResponseFormat = false,
                history = history,
                temperature = temperature,
                maxTokens = maxTokens,
            )
            return handleCompletionResponse(postJson(key, fallback))
        }
        return handleCompletionResponse(response)
    }

    private fun postJson(key: String, payload: JsonObject): HttpResponse<String> {
        val httpRequest = HttpRequest.newBuilder()
            .uri(URI.create(endpointUrl))
            .timeout(Duration.ofSeconds(35))
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(payload)))
            .build()
        return httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString())
    }

    private fun postGeminiNative(key: String, payload: JsonObject): HttpResponse<String> {
        val url = endpointUrl.replace("{model}", model)
        val httpRequest = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(35))
            .header("x-goog-api-key", key)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(payload)))
            .build()
        return httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString())
    }

    private fun handleGeminiNativeResponse(response: HttpResponse<String>): String {
        if (response.statusCode() !in 200..299) {
            val detail = extractApiErrorMessage(response.body())
            throw IllegalStateException(detail ?: "Gemini API returned HTTP ${response.statusCode()}.")
        }
        val root = runCatching {
            JsonParser.parseString(response.body()).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull() ?: throw IllegalStateException("Gemini API returned an invalid JSON payload.")

        val candidates = root.get("candidates")?.takeIf { it.isJsonArray }?.asJsonArray
        val firstCandidate = candidates?.takeIf { it.size() > 0 }?.get(0)?.takeIf { it.isJsonObject }?.asJsonObject
        val contentObj = firstCandidate?.get("content")?.takeIf { it.isJsonObject }?.asJsonObject
        val parts = contentObj?.get("parts")?.takeIf { it.isJsonArray }?.asJsonArray
        val joined = parts?.mapNotNull { elem ->
            elem.takeIf { it.isJsonObject }?.asJsonObject?.optString("text")
        }?.joinToString("")?.trim()

        return joined?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Gemini API returned an empty response.")
    }

    private fun handleCompletionResponse(response: HttpResponse<String>): String {
        if (response.statusCode() !in 200..299) {
            val detail = extractApiErrorMessage(response.body())
            throw IllegalStateException(detail ?: "${provider.displayName} returned HTTP ${response.statusCode()}.")
        }
        val root = runCatching {
            JsonParser.parseString(response.body()).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull() ?: throw IllegalStateException("${provider.displayName} returned an invalid JSON payload.")

        val choices = root.get("choices")?.takeIf { it.isJsonArray }?.asJsonArray
        val firstChoice = choices?.takeIf { it.size() > 0 }?.get(0)?.takeIf { it.isJsonObject }?.asJsonObject
        val message = firstChoice?.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
        return message?.optString("content")
            ?: throw IllegalStateException("${provider.displayName} returned empty completion content.")
    }

    internal fun buildGeminiNativePayload(
        systemPrompt: String,
        userPrompt: String,
        history: List<ChatTurnPayload> = emptyList(),
        expectJson: Boolean = false,
        temperature: Double = 0.65,
        maxTokens: Int = 1024,
    ): JsonObject =
        JsonObject().apply {
            add(
                "systemInstruction",
                JsonObject().apply {
                    add(
                        "parts",
                        JsonArray().apply {
                            add(JsonObject().apply { addProperty("text", systemPrompt) })
                        },
                    )
                },
            )
            add(
                "contents",
                JsonArray().apply {
                    history.forEach { turn ->
                        add(
                            JsonObject().apply {
                                addProperty("role", if (turn.role == "assistant") "model" else "user")
                                add(
                                    "parts",
                                    JsonArray().apply {
                                        add(JsonObject().apply { addProperty("text", turn.content) })
                                    },
                                )
                            },
                        )
                    }
                    add(
                        JsonObject().apply {
                            addProperty("role", "user")
                            add(
                                "parts",
                                JsonArray().apply {
                                    add(JsonObject().apply { addProperty("text", userPrompt) })
                                },
                            )
                        },
                    )
                },
            )
            add(
                "generationConfig",
                JsonObject().apply {
                    addProperty("temperature", temperature)
                    addProperty("maxOutputTokens", maxTokens)
                    if (expectJson) {
                        addProperty("responseMimeType", "application/json")
                    }
                },
            )
        }

    internal fun buildCompletionPayload(
        systemPrompt: String,
        userPrompt: String,
        includeResponseFormat: Boolean = true,
        history: List<ChatTurnPayload> = emptyList(),
        temperature: Double = 0.2,
        maxTokens: Int = 512,
    ): JsonObject =
        JsonObject().apply {
            addProperty("model", model)
            if (includeResponseFormat) {
                add("response_format", JsonObject().apply { addProperty("type", "json_object") })
            }
            add(
                "messages",
                JsonArray().apply {
                    add(
                        JsonObject().apply {
                            addProperty("role", "system")
                            addProperty("content", systemPrompt)
                        },
                    )
                    history.forEach { turn ->
                        add(
                            JsonObject().apply {
                                addProperty("role", turn.role)
                                addProperty("content", turn.content)
                            },
                        )
                    }
                    add(
                        JsonObject().apply {
                            addProperty("role", "user")
                            addProperty("content", userPrompt)
                        },
                    )
                },
            )
            addProperty("temperature", temperature)
            addProperty("top_p", 0.95)
            addProperty("max_tokens", maxTokens)
            addProperty("stream", false)
            if (provider == AiProvider.NVIDIA) {
                add(
                    "chat_template_kwargs",
                    JsonObject().apply { addProperty("enable_thinking", false) },
                )
            }
        }

    internal fun parseIntentResponse(rawContent: String): InterpretedIntentResponse {
        val json = extractJsonObject(rawContent)
        val intent = json.optString("intent")?.uppercase()
            ?.takeIf { it in ALLOWED_INTENTS }
            ?: throw IllegalArgumentException("Unsupported dynamic intent returned.")
        return InterpretedIntentResponse(
            intent = intent,
            thought = json.optString("thought").orEmpty(),
            appPackage = json.optString("appPackage"),
            appName = json.optString("appName"),
            contactQuery = json.optString("contactQuery"),
            messageText = json.optString("messageText"),
            emailSubject = json.optString("emailSubject"),
            calendarTitle = json.optString("calendarTitle"),
            mediaQuery = json.optString("mediaQuery"),
            mediaPlatform = json.optString("mediaPlatform"),
            searchQuery = json.optString("searchQuery"),
            navigate = json.optBoolean("navigate"),
            cameraVideo = json.optBoolean("cameraVideo"),
            alarmHour = json.optInt("alarmHour"),
            alarmMinute = json.optInt("alarmMinute"),
            timerSeconds = json.optInt("timerSeconds"),
            torchEnabled = json.optBoolean("torchEnabled"),
            volumeStream = json.optString("volumeStream"),
            volumePercent = json.optInt("volumePercent"),
            volumeDirection = json.optString("volumeDirection"),
            settingsTarget = json.optString("settingsTarget"),
            answerText = json.optString("answerText"),
            agentGoal = json.optString("agentGoal"),
        )
    }

    internal fun parseAgentPlanResponse(rawContent: String): AgentPlanResponse {
        val json = extractJsonObject(rawContent)
        val action = json.optString("action")?.uppercase()
            ?.takeIf { it in ALLOWED_REACT_ACTIONS }
            ?: throw IllegalArgumentException("${provider.displayName} returned an unknown ReAct action.")
        val coords = json.get("coordinates")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { elem ->
            elem.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asDouble
                ?.toFloat()
                ?.takeIf { it.isFinite() }
        }
        return AgentPlanResponse(
            thought = json.optString("thought").orEmpty(),
            action = action,
            targetNodeId = json.optString("targetNodeId"),
            coordinates = coords,
            textInput = json.optString("textInput"),
            scrollDirection = json.optString("scrollDirection"),
            systemCommand = json.optString("systemCommand"),
            expectedOutcome = json.optString("expectedOutcome").orEmpty(),
        )
    }

    private fun extractJsonObject(rawContent: String): JsonObject {
        val cleaned = rawContent
            .replace(THINK_BLOCK_REGEX, "")
            .replace(CODE_FENCE_START_REGEX, "")
            .replace(CODE_FENCE_END_REGEX, "")
            .trim()
        val slice = findFirstJsonObject(cleaned)
            ?: throw IllegalStateException("${provider.displayName} response did not contain a JSON object.")
        return runCatching { JsonParser.parseString(slice).asJsonObject }
            .getOrElse { throw IllegalStateException("${provider.displayName} returned malformed JSON.") }
    }

    private fun findFirstJsonObject(text: String): String? {
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> if (depth > 0) inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> if (depth > 0) {
                    depth--
                    if (depth == 0 && start >= 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun extractApiErrorMessage(body: String?): String? =
        runCatching {
            val root = JsonParser.parseString(body.orEmpty()).asJsonObject
            val nested = root.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
            (nested?.optString("message")
                ?: root.optString("detail")
                ?: root.optString("title")
                ?: root.optString("message"))?.take(180)
        }.getOrNull()

    private fun JsonObject.optString(key: String): String? {
        val element: JsonElement = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive) return null
        return runCatching { element.asString }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.optInt(key: String): Int? {
        val element: JsonElement = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
        return runCatching { element.asInt }.getOrNull()
    }

    private fun JsonObject.optBoolean(key: String): Boolean? {
        val element: JsonElement = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) return null
        return runCatching { element.asBoolean }.getOrNull()
    }

    companion object {
        const val CHAT_COMPLETIONS_URL = "https://integrate.api.nvidia.com/v1/chat/completions"
        const val DEFAULT_MODEL = "nvidia/nemotron-3-ultra-550b-a55b"
        const val GEMINI_NATIVE_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        const val DEFAULT_OPENAI_URL = "https://api.openai.com/v1/chat/completions"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"

        fun fromEnvironment(env: (String) -> String? = System::getenv): NvidiaNimProxy {
            val preferred = env("AI_PROVIDER")?.trim()?.lowercase().orEmpty()
            val geminiKey = env("GEMINI_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
            val nvidiaKey = env("NVIDIA_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
            val genericKey = env("AI_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
                ?: env("OPENAI_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }

            val geminiModel = env("GEMINI_MODEL")?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_GEMINI_MODEL
            val nvidiaModel = env("NVIDIA_MODEL")?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_MODEL
            val openAiModel = env("AI_MODEL")?.trim()?.takeIf { it.isNotEmpty() }
                ?: env("OPENAI_MODEL")?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_OPENAI_MODEL
            val openAiUrl = env("AI_BASE_URL")?.trim()?.takeIf { it.isNotEmpty() }
                ?: env("OPENAI_BASE_URL")?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_OPENAI_URL

            return when {
                preferred == "gemini" && geminiKey != null ->
                    NvidiaNimProxy(geminiKey, geminiModel, GEMINI_NATIVE_URL, AiProvider.GEMINI)
                preferred == "nvidia" && nvidiaKey != null ->
                    NvidiaNimProxy(nvidiaKey, nvidiaModel, CHAT_COMPLETIONS_URL, AiProvider.NVIDIA)
                preferred in setOf("openai", "groq", "custom") && genericKey != null ->
                    NvidiaNimProxy(genericKey, openAiModel, openAiUrl, AiProvider.OPENAI_COMPATIBLE)
                geminiKey != null ->
                    NvidiaNimProxy(geminiKey, geminiModel, GEMINI_NATIVE_URL, AiProvider.GEMINI)
                nvidiaKey != null ->
                    NvidiaNimProxy(nvidiaKey, nvidiaModel, CHAT_COMPLETIONS_URL, AiProvider.NVIDIA)
                genericKey != null ->
                    NvidiaNimProxy(genericKey, openAiModel, openAiUrl, AiProvider.OPENAI_COMPATIBLE)
                else ->
                    NvidiaNimProxy(null, nvidiaModel, CHAT_COMPLETIONS_URL, AiProvider.NVIDIA)
            }
        }

        private val ALLOWED_INTENTS = setOf(
            "OPEN_APP",
            "DIAL_CONTACT",
            "DRAFT_SMS",
            "WHATSAPP_MESSAGE",
            "DRAFT_EMAIL",
            "IN_APP_SEARCH",
            "MAPS_ACTION",
            "OPEN_CAMERA",
            "CREATE_CALENDAR_EVENT",
            "PLAY_MEDIA",
            "WEB_SEARCH",
            "SET_ALARM",
            "SET_TIMER",
            "TOGGLE_TORCH",
            "SET_VOLUME",
            "OPEN_SETTINGS",
            "LOCK_SCREEN",
            "ANSWER_TEXT",
            "NEEDS_SCREEN_AGENT",
            "BLOCKED",
        )
        private val ALLOWED_REACT_ACTIONS = setOf(
            "CLICK",
            "TYPE",
            "SCROLL",
            "SYSTEM_ACTION",
            "FINISH",
            "FAIL",
        )
        private val THINK_BLOCK_REGEX = Regex("""(?is)<think>.*?</think>""")
        private val CODE_FENCE_START_REGEX = Regex("""(?i)^```(?:json)?\s*""")
        private val CODE_FENCE_END_REGEX = Regex("""\s*```$""")
    }
}
