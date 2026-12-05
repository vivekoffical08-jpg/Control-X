package com.controlx.agent

import android.content.Context
import android.text.format.DateFormat
import com.controlx.accessibility.ControlAccessibilityService
import com.controlx.domain.FastPathResult
import com.controlx.platform.AppCatalogManager
import com.controlx.platform.CommandApiClient
import com.controlx.platform.PermissionRepository
import com.controlx.router.AppRequest
import com.controlx.router.FastPathRouter
import com.controlx.router.InstalledAppActions
import com.controlx.security.SensitiveActionDecision
import com.controlx.security.SensitiveActionPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

class ChatbotEngine(
    context: Context,
    private val commandApiClient: CommandApiClient = CommandApiClient(context),
) {
    private val appContext = context.applicationContext
    private val router = FastPathRouter(appContext)
    private val backendAiClient = BackendAiClient(commandApiClient)
    private val sensitiveActionPolicy = SensitiveActionPolicy()
    private val permissionRepository = PermissionRepository(appContext)

    suspend fun sendMessage(rawInput: String): String? {
        val text = rawInput.trim()
        if (text.isEmpty()) return null
        ChatSessionManager.ensureLoaded(appContext)
        ChatSessionManager.appendUser(appContext, text)

        val safety = sensitiveActionPolicy.evaluate(text)
        if (safety is SensitiveActionDecision.Blocked) {
            ChatSessionManager.appendAssistant(appContext, safety.reason, metaLabel = "Blocked", isError = true)
            return safety.reason
        }

        val quickLocalInfo = when (text.trimEnd('?', '!', '.').lowercase()) {
            "what time is it", "what's the time", "tell me the time", "current time" ->
                "It's ${DateFormat.getTimeFormat(appContext).format(Date())}."
            "what's the date", "what is today's date", "today's date" ->
                "Today is ${DateFormat.getLongDateFormat(appContext).format(Date())}."
            "what day is it" -> "It's ${DateFormat.format("EEEE", Date())}."
            else -> null
        }
        if (quickLocalInfo != null) {
            ChatSessionManager.appendAssistant(appContext, quickLocalInfo, metaLabel = "Offline")
            return quickLocalInfo
        }

        val appRequest = AppRequest.parse(text)
        if (appRequest != null) {
            val response = withContext(Dispatchers.IO) {
                InstalledAppActions.response(appContext, appRequest)
            }
            ChatSessionManager.appendAssistant(appContext, response, metaLabel = "Action")
            return response
        }

        if (LocalChatbotHelper.isExplicitDeviceAction(text)) {
            val routeResult = withContext(Dispatchers.Default) { router.route(text) }
            when (routeResult) {
                is FastPathResult.Executed -> {
                    ChatSessionManager.appendAssistant(appContext, routeResult.message, metaLabel = "Action")
                    return routeResult.message
                }
                is FastPathResult.Error -> {
                    ChatSessionManager.appendAssistant(appContext, routeResult.reason, metaLabel = "Action", isError = true)
                    return routeResult.reason
                }
                FastPathResult.Unhandled -> Unit
            }
        }

        if (commandApiClient.isConfigured()) {
            val historyBeforeCurrent = ChatSessionManager.recentApiHistory(limit = 16).dropLast(1)
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    if (AppCatalogManager.snapshot().isEmpty()) {
                        AppCatalogManager.refresh(appContext)
                    }
                    val perms = permissionRepository.snapshot()
                    backendAiClient.chat(
                        message = text,
                        history = historyBeforeCurrent,
                        installedApps = AppCatalogManager.snapshot(),
                        capabilities = DeviceCapabilities(
                            contactsGranted = perms.contactsGranted,
                            accessibilityEnabled = ControlAccessibilityService.isActive(),
                            deviceAdminActive = perms.deviceAdminActive,
                        ),
                    )
                }
            }
            return result.fold(
                onSuccess = { reply ->
                    val label = listOfNotNull(
                        reply.provider.takeIf { it.isNotBlank() }?.uppercase(),
                        reply.model.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { "Cloud AI" }
                    ChatSessionManager.appendAssistant(appContext, reply.reply, metaLabel = label)
                    reply.reply
                },
                onFailure = { error ->
                    val msg = error.message ?: "Could not reach backend AI."
                    ChatSessionManager.appendAssistant(appContext, msg, metaLabel = "Error", isError = true)
                    msg
                },
            )
        }

        val offlineReply = LocalChatbotHelper.replyOfflineSmallTalk(text)
        if (offlineReply != null) {
            ChatSessionManager.appendAssistant(appContext, offlineReply, metaLabel = "Offline")
            return offlineReply
        }

        val fallback = "Offline helper active. I can run device actions (e.g. 'Call Mom', 'Open WhatsApp and say hi', 'Set 5 minute timer') and basic math offline. Connect your Gemini / NVIDIA backend URL in Setup & AI for full AI chatbot conversations."
        ChatSessionManager.appendAssistant(appContext, fallback, metaLabel = "Offline")
        return fallback
    }
}
