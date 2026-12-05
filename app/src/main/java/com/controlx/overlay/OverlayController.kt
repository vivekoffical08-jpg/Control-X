package com.controlx.overlay

import android.content.Context
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.text.format.DateFormat
import java.util.Date
import com.controlx.accessibility.ControlAccessibilityService
import com.controlx.agent.BackendAiClient
import com.controlx.agent.DeviceCapabilities
import com.controlx.agent.UniversalTaskRunner
import com.controlx.agent.UniversalTaskRunner.TaskResult
import com.controlx.domain.AgentAction
import com.controlx.domain.FastPathResult
import com.controlx.input.VoiceInputManager
import com.controlx.platform.AppCatalogManager
import com.controlx.platform.CommandApiClient
import com.controlx.platform.PermissionRepository
import com.controlx.router.DynamicActionExecutor
import com.controlx.router.DynamicExecutionResult
import com.controlx.router.FastPathRouter
import com.controlx.security.ExecutionGuard
import com.controlx.security.PaymentSafeModeMonitor
import com.controlx.security.SensitiveActionDecision
import com.controlx.security.SensitiveActionPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OverlayController(
    context: Context,
    private val executionGuard: ExecutionGuard = ExecutionGuard.shared,
) {
    var onOverlayVisibilityChanged: ((Boolean) -> Unit)? = null
    var onSystemVoiceFallbackRequested: (() -> Unit)? = null

    var keepVisibleForSwitch: (() -> Boolean)? = null
    private var switchingApps = false
    private var triedSystemVoiceFallback = false
    private var retryListening: Job? = null
    private val appContext = context.applicationContext
    private val manager = AssistantOverlayManager(context, executionGuard)
    private val voiceInput by lazy { VoiceInputManager(appContext) }
    private val router = FastPathRouter(appContext)
    private val dynamicExecutor = DynamicActionExecutor(appContext, router)
    private val commandApiClient by lazy { CommandApiClient(appContext) }
    private val backendAiClient by lazy { BackendAiClient(commandApiClient) }
    private val taskRunner by lazy { UniversalTaskRunner(appContext, commandApiClient) }
    private val permissionRepository by lazy { PermissionRepository(appContext) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var spokenTurn = false
    private var speech: AssistantSpeech? = null
    private var previousQuestion: String? = null
    private var previousAnswer: String? = null
    private val chatHistory = mutableListOf<com.controlx.agent.ChatTurn>()
    private val sensitiveActionPolicy = SensitiveActionPolicy()
    private var pendingAgentConfirmation: CompletableDeferred<Boolean>? = null
    private var commandJob: Job? = null
    private var followUpTimeout: Job? = null

    init {
        manager.onDismissRequested = { hide() }
        manager.onEmergencyAbort = { emergencyAbort() }
        manager.onTranscriptSubmit = { command ->
            submitCommand(command)
        }
        manager.onListenRequested = {
            cancelInteraction()
            startListening()
        }
        manager.onSystemVoiceRequested = {
            cancelInteraction()
            triedSystemVoiceFallback = true
            onSystemVoiceFallbackRequested?.invoke()
        }
        manager.onAgentActionApproval = { approved ->
            pendingAgentConfirmation?.complete(approved)
        }

        scope.launch {
            executionGuard.stopped.collectLatest { stopped ->
                if (stopped) {
                    cancelInteraction()
                    dismissImmediate()
                }
            }
        }
        scope.launch {
            PaymentSafeModeMonitor.shared.state.collectLatest { state ->
                if (state.active) pauseForPayment()
            }
        }
    }

    fun setCompact(compact: Boolean) = manager.setCompact(compact)

    fun show(): Boolean {
        if ((manager.needsOverlayPermission && !Settings.canDrawOverlays(appContext)) ||
            PaymentSafeModeMonitor.shared.isActive
        ) return false
        executionGuard.reset()
        triedSystemVoiceFallback = false
        if (!manager.show()) return false
        onOverlayVisibilityChanged?.invoke(true)
        startListening()
        return true
    }

    fun submitExternalTranscript(command: String) {
        val cleaned = command.trim()
        if (cleaned.isEmpty()) return
        scope.launch(Dispatchers.Main.immediate) {
            manager.updateTranscript(cleaned, 0)
            submitCommand(cleaned, fromVoice = true)
        }
    }

    fun notifyVoiceFallbackUnavailable() {
        scope.launch(Dispatchers.Main.immediate) {
            manager.setState(OverlayState.IDLE)
            manager.updateTranscript(
                "No speech recognizer found on this device. Tap Type below to enter a command.",
                0,
            )
        }
    }

    fun hide() {
        cancelInteraction()
        dismiss()
    }

    fun emergencyAbort() {
        executionGuard.stop()
        cancelInteraction()
        dismissImmediate()
    }

    fun destroy() {
        cancelInteraction()
        speech?.close()
        speech = null
        manager.hide()
        onOverlayVisibilityChanged?.invoke(false)
        scope.cancel()
    }

    private fun startListening(previousAnswer: String? = null) {
        if (PaymentSafeModeMonitor.shared.isActive) {
            pauseForPayment()
            return
        }
        manager.setState(OverlayState.LISTENING)
        manager.updateTranscript(previousAnswer ?: "Listening...", 0)
        if (switchingApps) {
            followUpTimeout = scope.launch {
                delay(12_000)
                hide()
            }
        } else if (previousAnswer != null) {
            followUpTimeout = scope.launch {
                delay(8_000)
                voiceInput.stopListening()
                manager.setState(OverlayState.IDLE)
            }
        }
        recognize(previousAnswer)
    }

    private fun recognize(previousAnswer: String?) {
        voiceInput.startListening(
            onPartial = { text ->
                scope.launch(Dispatchers.Main.immediate) {
                    if (previousAnswer == null) manager.updateTranscript(text, 35)
                }
            },
            onFinal = { text ->
                scope.launch(Dispatchers.Main.immediate) {
                    manager.updateTranscript(text, 35)
                    submitCommand(text, fromVoice = true)
                }
            },
            onError = { error ->
                scope.launch(Dispatchers.Main.immediate) {
                    if (switchingApps && (error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        voiceInput.stopListening()
                        retryListening = scope.launch {
                            delay(350)
                            if (switchingApps) recognize(previousAnswer)
                        }
                        return@launch
                    }
                    if (switchingApps) {
                        hide()
                        return@launch
                    }
                    followUpTimeout?.cancel()
                    manager.setState(OverlayState.IDLE)
                    if (previousAnswer != null &&
                        (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    ) return@launch
                    if (!triedSystemVoiceFallback &&
                        com.controlx.input.RecognizerProvider.shouldTrySystemDialogFallback(error) &&
                        onSystemVoiceFallbackRequested != null
                    ) {
                        triedSystemVoiceFallback = true
                        manager.updateTranscript("Opening system voice input...", 0)
                        onSystemVoiceFallbackRequested?.invoke()
                        return@launch
                    }
                    manager.updateTranscript(
                        "${com.controlx.input.RecognizerProvider.humanReadableError(error)} Tap Type below or Speak to retry.",
                        0,
                    )
                }
            },
        )
    }

    private fun submitCommand(command: String, fromVoice: Boolean = false) {
        if (PaymentSafeModeMonitor.shared.isActive) {
            pauseForPayment()
            return
        }
        cancelInteraction()
        spokenTurn = fromVoice
        if (command.trim().trimEnd('.', '!').lowercase() in setOf("stop listening", "goodbye", "dismiss assistant")) {
            hide()
            return
        }
        commandJob = scope.launch { processCommand(command) }
    }

    private suspend fun processCommand(command: String) {
        if (PaymentSafeModeMonitor.shared.isActive) {
            pauseForPayment()
            return
        }
        val request = com.controlx.router.AppRequest.parse(command)
        if (request != null) {
            val message = when {
                request is com.controlx.router.AppRequest.Payment && (manager.needsOverlayPermission || switchingApps) ->
                    "Open the Control X voice screen to prepare a payment."
                request is com.controlx.router.AppRequest.Share &&
                    sensitiveActionPolicy.evaluate(request.text) is SensitiveActionDecision.Blocked ->
                    "This text contains a protected operation."
                else -> withContext(Dispatchers.IO) {
                    com.controlx.router.InstalledAppActions.response(appContext, request)
                }
            }
            if (request is com.controlx.router.AppRequest.Help) reply(message, 0)
            else {
                manager.setState(OverlayState.IDLE)
                manager.updateTranscript(message, 0)
            }
            return
        }
        when (val sensitive = sensitiveActionPolicy.evaluate(command)) {
            is SensitiveActionDecision.Blocked -> {
                manager.setState(OverlayState.PARSING)
                manager.updateTranscript("✕ ${sensitive.reason}", 0)
                return
            }
            SensitiveActionDecision.Allowed -> Unit
        }
        manager.setState(OverlayState.PARSING)
        manager.updateTranscript("Processing: $command", 0)

        if (tryAppSwitch(command)) return
        val started = System.nanoTime()
        val normalizedLower = com.controlx.router.OfflineCommandParser.normalizeSpokenCommand(command).lowercase()
        if (normalizedLower in setOf("clear chat", "new conversation", "reset chat", "start fresh", "start over")) {
            chatHistory.clear()
            previousQuestion = null
            previousAnswer = null
            reply("Started a fresh conversation. What would you like to talk about?", 0, userTurn = command)
            return
        }
        val offlineAnswer = when (normalizedLower) {
            "what can you do", "help me use control x" ->
                "I can open apps, call contacts, send WhatsApp or SMS drafts, navigate in Maps, set timers, and chat with you. Connect a server URL in Setup & AI for full Cloud AI chatbot answers."
            "what time is it", "what's the time", "tell me the time", "current time" ->
                "It's ${DateFormat.getTimeFormat(appContext).format(Date())}."
            "what's the date", "what is today's date", "today's date" ->
                "Today is ${DateFormat.getLongDateFormat(appContext).format(Date())}."
            "what day is it" -> "It's ${DateFormat.format("EEEE", Date())}."
            else -> if (!backendAiClient.isConfigured()) {
                com.controlx.router.OfflineChatbot.reply(command)
            } else null
        }
        if (offlineAnswer != null) {
            reply(offlineAnswer, 0, userTurn = command)
            return
        }
        val result = withContext(Dispatchers.Default) {
            router.route(command)
        }
        val elapsed = (System.nanoTime() - started) / 1_000_000

        logCommandAsync(command, result, elapsed)

        if (executionGuard.checkCanContinue().let { it is com.controlx.security.GuardResult.Blocked }) {
            dismissImmediate()
            return
        }

        when (result) {
            is FastPathResult.Executed -> {
                manager.setState(OverlayState.EXECUTING)
                manager.updateTranscript("✓ ${result.message}", elapsed)
                val selectionQuery = result.youtubeSelectionQuery ?: command.takeIf {
                    it.startsWith("play ", ignoreCase = true) && com.controlx.router.TargetedCommand.parse(it) == null
                }?.substringAfter(' ')
                if (manager.needsOverlayPermission && selectionQuery != null &&
                    ControlAccessibilityService.isActive() && backendAiClient.isConfigured()
                ) {
                    runYouTubeSelectionIfAccessible(selectionQuery, elapsed)
                }
                delay(800)
                dismiss()
            }
            FastPathResult.Unhandled -> handleWithBackendOrAgent(command, started)
            is FastPathResult.Error -> {
                manager.setState(OverlayState.PARSING)
                manager.updateTranscript("✕ ${result.reason}", elapsed)
            }
        }
    }

    private suspend fun tryAppSwitch(command: String): Boolean {
        val target = com.controlx.router.AppSwitchCommand.target(command) ?: return false
        val compact = keepVisibleForSwitch ?: return false
        val app = withContext(Dispatchers.Default) {
            if (AppCatalogManager.snapshot().isEmpty()) AppCatalogManager.refresh(appContext)
            val key = com.controlx.platform.LocalCatalogMatcher.normalize(target)
            AppCatalogManager.snapshot().filter { it.launchable }.singleOrNull {
                it.packageName.equals(target, true) ||
                    com.controlx.platform.LocalCatalogMatcher.normalize(it.label) == key
            }
        } ?: return false
        val canContinue = spokenTurn && !app.canHandleUpi &&
            !com.controlx.security.PaymentAppPolicy.matches(app.packageName) &&
            appContext.getSharedPreferences("voice_style", Context.MODE_PRIVATE).getBoolean("follow_up", true)
        switchingApps = canContinue && compact()
        if (!runCatching { com.controlx.router.AppLauncher.launch(appContext, app.packageName) }.getOrDefault(false)) {
            manager.updateTranscript("Could not open ${app.label}.", 0)
            if (switchingApps) startListening(previousAnswer = "Could not open ${app.label}. Say another app name.")
            return true
        }
        if (switchingApps) startListening(previousAnswer = "Say another app to open, or say stop listening.")
        else hide()
        return true
    }

    private suspend fun handleWithBackendOrAgent(command: String, startedNs: Long) {
        if (!backendAiClient.isConfigured()) {
            val elapsed = (System.nanoTime() - startedNs) / 1_000_000
            manager.setState(OverlayState.IDLE)
            manager.updateTranscript(
                "Offline mode: try 'Call Mom', 'Open WhatsApp and say hi', 'Search jazz on YouTube', 'Navigate home', or 'Set 5 minute timer'. Add an optional server URL in Setup & AI for Cloud AI.",
                elapsed,
            )
            return
        }

        manager.setState(OverlayState.PARSING)
        val interpreted = runCatching {
            withContext(Dispatchers.IO) {
                if (AppCatalogManager.snapshot().isEmpty()) {
                    AppCatalogManager.refresh(appContext)
                }
                val perms = permissionRepository.snapshot()
                backendAiClient.interpretIntent(
                    command = command,
                    installedApps = AppCatalogManager.snapshot(),
                    capabilities = DeviceCapabilities(
                        contactsGranted = perms.contactsGranted,
                        accessibilityEnabled = ControlAccessibilityService.isActive(),
                        deviceAdminActive = perms.deviceAdminActive,
                    ),
                    previousQuestion = previousQuestion,
                    previousAnswer = previousAnswer,
                    conversationHistory = chatHistory.toList(),
                )
            }
        }

        val elapsed = (System.nanoTime() - startedNs) / 1_000_000
        if (interpreted.isFailure) {
            (interpreted.exceptionOrNull() as? CancellationException)?.let { throw it }
            val message = interpreted.exceptionOrNull()?.message ?: "Backend AI request failed."
            manager.updateTranscript("✕ $message", elapsed)
            return
        }

        when (val outcome = dynamicExecutor.execute(interpreted.getOrThrow(), command)) {
            is DynamicExecutionResult.Answer -> {
                previousQuestion = command.take(500)
                previousAnswer = outcome.text.take(1500)
                reply(outcome.text, elapsed, userTurn = command)
            }
            is DynamicExecutionResult.Executed -> {
                manager.setState(OverlayState.EXECUTING)
                manager.updateTranscript("✓ ${outcome.message}", elapsed)
                delay(800)
                dismiss()
            }
            is DynamicExecutionResult.NeedsScreenAgent -> {
                if (!manager.needsOverlayPermission) {
                    manager.updateTranscript("For on-screen taps, open the screen automation overlay from Settings.", elapsed)
                    return
                }
                val agentResult = taskRunner.run(outcome.goal, outcome.launchTarget) { action ->
                    requestAgentActionApproval(action)
                }
                val totalElapsed = (System.nanoTime() - startedNs) / 1_000_000
                when (agentResult) {
                    is TaskResult.Executed -> {
                        manager.setState(OverlayState.EXECUTING)
                        manager.updateTranscript("✓ ${agentResult.message}", totalElapsed)
                        delay(800)
                        dismiss()
                    }
                    is TaskResult.Error -> {
                        manager.setState(OverlayState.PARSING)
                        manager.updateTranscript("✕ ${agentResult.reason}", totalElapsed)
                    }
                }
            }
            is DynamicExecutionResult.Error -> {
                manager.setState(OverlayState.PARSING)
                manager.updateTranscript("✕ ${outcome.reason}", elapsed)
            }
        }
    }

    private fun reply(text: String, elapsed: Long, userTurn: String? = null) {
        if (!userTurn.isNullOrBlank()) {
            chatHistory += com.controlx.agent.ChatTurn("user", userTurn.trim().take(500))
        }
        chatHistory += com.controlx.agent.ChatTurn("assistant", text.trim().take(1500))
        while (chatHistory.size > 10) {
            chatHistory.removeAt(0)
        }
        val rendered = if (chatHistory.size >= 2) {
            chatHistory.takeLast(4).joinToString("\n\n") { turn ->
                val speaker = if (turn.role == "user") "You" else "Control X"
                "$speaker: ${turn.content}"
            }
        } else {
            text
        }
        manager.setState(OverlayState.IDLE)
        manager.updateTranscript(rendered, elapsed)
        val output = speech ?: AssistantSpeech(appContext).also { speech = it }
        val followUp: (() -> Unit)? = if (spokenTurn && appContext.getSharedPreferences("voice_style", Context.MODE_PRIVATE).getBoolean("follow_up", true)) {
            { startListening(previousAnswer = rendered) }
        } else null
        output.speak(text, followUp)
    }

    private suspend fun runYouTubeSelectionIfAccessible(query: String, elapsed: Long) {
        manager.updateTranscript(
            "✓ Opening playback and selecting the first accessible match.",
            elapsed,
        )
        val mediaGoal =
            "In the currently open YouTube or browser media screen, search for $query, wait for results, and play the first clearly matching video or track."
        val agentResult = taskRunner.run(mediaGoal) { action ->
            requestAgentActionApproval(action)
        }
        when (agentResult) {
            is TaskResult.Executed ->
                manager.updateTranscript("✓ Media result selected.", elapsed)
            is TaskResult.Error ->
                manager.updateTranscript("✕ ${agentResult.reason}", elapsed)
        }
    }

    private fun logCommandAsync(command: String, result: FastPathResult, elapsed: Long) {
        val recordStatus = when (result) {
            is FastPathResult.Executed -> "executed"
            FastPathResult.Unhandled -> "unhandled"
            is FastPathResult.Error -> "error"
        }
        val recordMessage = when (result) {
            is FastPathResult.Executed -> result.message
            FastPathResult.Unhandled -> "Forwarded to dynamic backend router."
            is FastPathResult.Error -> result.reason
        }
        scope.launch(Dispatchers.IO) {
            if (commandApiClient.isConfigured()) {
                commandApiClient.saveCommand(
                    commandText = command,
                    source = "overlay",
                    resultStatus = recordStatus,
                    resultMessage = recordMessage,
                    latencyMs = elapsed,
                )
            }
        }
    }

    private fun dismiss() {
        dismissImmediate()
        executionGuard.reset()
    }

    private fun dismissImmediate() {
        switchingApps = false
        chatHistory.clear()
        previousQuestion = null
        previousAnswer = null
        manager.hide()
        onOverlayVisibilityChanged?.invoke(false)
    }

    private fun cancelInteraction() {
        commandJob?.cancel()
        retryListening?.cancel()
        followUpTimeout?.cancel()
        followUpTimeout = null
        pendingAgentConfirmation?.complete(false)
        voiceInput.stopListening()
        speech?.stop()
    }

    private fun pauseForPayment() {
        executionGuard.stop()
        cancelInteraction()
        dismissImmediate()
    }

    private suspend fun requestAgentActionApproval(action: AgentAction): Boolean {
        pendingAgentConfirmation?.cancel()
        val confirmation = CompletableDeferred<Boolean>()
        pendingAgentConfirmation = confirmation
        manager.requestAgentActionApproval(
            action.thought.ifBlank { action.action.name.lowercase() },
        )
        return try {
            confirmation.await()
        } finally {
            pendingAgentConfirmation = null
            manager.clearAgentActionApproval()
        }
    }
}
