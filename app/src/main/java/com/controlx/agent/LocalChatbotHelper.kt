package com.controlx.agent

import java.math.BigDecimal
import java.math.RoundingMode

internal object LocalChatbotHelper {
    private val MATH_REGEX = Regex(
        """^(?:(?:what\s+is|calculate|compute|solve)\s+)?(-?\d+(?:\.\d+)?)\s*(plus|\+|minus|-|times|multiplied by|\*|x|divided by|over|/)\s*(-?\d+(?:\.\d+)?)$""",
        RegexOption.IGNORE_CASE,
    )

    fun replyOfflineSmallTalk(rawInput: String): String? {
        val normalized = rawInput.trim().trimEnd('?', '!', '.').lowercase()
        if (normalized.isEmpty()) return null

        when (normalized) {
            "hi", "hello", "hey", "hey control x", "hi control x", "good morning", "good evening", "good afternoon" ->
                return "Hey! I'm Control X. I can open apps, call contacts, send WhatsApp or SMS drafts, navigate Maps, set timers, or chat when connected to your Gemini / NVIDIA backend."
            "how are you", "how are you doing", "what's up" ->
                return "I'm ready to help! Try asking me to call someone, open WhatsApp and type a message, or connect a backend URL in Setup & AI for full conversational AI."
            "who are you", "what is your name", "what are you" ->
                return "I'm Control X, your Android voice assistant and chatbot."
            "thanks", "thank you", "thank you very much" ->
                return "You're welcome! Let me know what you want to do next."
            "what can you do", "help", "help me", "help me use control x" ->
                return "Offline, I can open apps, dial contacts ('call Mom'), message on WhatsApp ('open WhatsApp and say hi'), search inside YouTube or Spotify, navigate Maps, open the camera, toggle flashlight, and set alarms/timers. Connect your backend URL in Setup & AI to unlock full Gemini / NVIDIA Nemotron chat."
        }

        val math = MATH_REGEX.matchEntire(normalized) ?: return null
        val left = math.groupValues[1].toBigDecimalOrNull() ?: return null
        val op = math.groupValues[2].lowercase()
        val right = math.groupValues[3].toBigDecimalOrNull() ?: return null
        val value: BigDecimal = when (op) {
            "plus", "+" -> left.add(right)
            "minus", "-" -> left.subtract(right)
            "times", "multiplied by", "*", "x" -> left.multiply(right)
            "divided by", "over", "/" -> {
                if (right.compareTo(BigDecimal.ZERO) == 0) return "Cannot divide by zero."
                left.divide(right, 4, RoundingMode.HALF_UP)
            }
            else -> return null
        }
        val formatted = value.stripTrailingZeros().toPlainString()
        return "The answer is $formatted."
    }

    fun isExplicitDeviceAction(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.endsWith("?")) return false
        val normalized = com.controlx.router.OfflineCommandParser.normalizeSpokenCommand(trimmed)
        if (QUESTION_START_REGEX.containsMatchIn(normalized)) return false
        if (com.controlx.router.OfflineCommandParser.parse(trimmed) != null) return true
        if (com.controlx.router.TargetedCommand.parse(trimmed) != null) return true
        if (com.controlx.router.AppRequest.parse(trimmed) != null) return true
        return EXPLICIT_ACTION_REGEX.containsMatchIn(normalized)
    }

    private val QUESTION_START_REGEX = Regex(
        """^(?:why|how|what|who|when|where|which|explain|tell me|describe|summarize|compare|write a|help me understand)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val EXPLICIT_ACTION_REGEX = Regex(
        """^(?:open|launch|turn\s+(?:on|off)|enable|disable|set\s+(?:alarm|timer|volume)|mute|unmute|go\s+(?:home|back)|lock\s+screen|play\s+.+)\b""",
        RegexOption.IGNORE_CASE,
    )
}
