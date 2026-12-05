package com.controlx.router

import kotlin.math.roundToLong

internal object OfflineChatbot {
    private val MATH_REGEX = Regex(
        """^(?:(?:what(?:'s|\s+is)|calculate|compute)\s+)?(-?\d+(?:\.\d+)?)\s*(plus|\+|minus|-|times|x|\*|multiplied by|divided by|/)\s*(-?\d+(?:\.\d+)?)$""",
        RegexOption.IGNORE_CASE,
    )

    fun reply(rawInput: String): String? {
        val cleaned = OfflineCommandParser.normalizeSpokenCommand(rawInput).lowercase()
        if (cleaned.isEmpty()) return null

        when (cleaned) {
            "hi", "hello", "hey", "hii", "namaste" ->
                return "Hey! I'm Control X. You can ask me to open apps, call someone, send WhatsApp messages, or connect Cloud AI in Setup & AI to talk like a full chatbot."
            "good morning", "good afternoon", "good evening" ->
                return "Good ${cleaned.substringAfter(' ')}! How can I help you today?"
            "how are you", "how are you doing", "whats up", "what's up" ->
                return "Doing great and ready to help! What should we open or talk about?"
            "who are you", "what is your name", "what's your name" ->
                return "I am Control X, your voice assistant and Android automation helper."
            "thanks", "thank you", "thank you very much" ->
                return "You're welcome! Anything else you need?"
            "tell me a joke" ->
                return "Why do programmers prefer dark mode? Because light attracts bugs."
        }

        MATH_REGEX.matchEntire(cleaned)?.let { match ->
            val left = match.groupValues[1].toDoubleOrNull() ?: return null
            val op = match.groupValues[2].lowercase()
            val right = match.groupValues[3].toDoubleOrNull() ?: return null
            val result = when (op) {
                "plus", "+" -> left + right
                "minus", "-" -> left - right
                "times", "x", "*", "multiplied by" -> left * right
                "divided by", "/" -> if (right == 0.0) return "You cannot divide by zero." else left / right
                else -> return null
            }
            val formatted = if (result % 1.0 == 0.0 && result in Long.MIN_VALUE.toDouble()..Long.MAX_VALUE.toDouble()) {
                result.roundToLong().toString()
            } else {
                "%.4f".format(result).trimEnd('0').trimEnd('.')
            }
            return "The answer is $formatted."
        }

        return null
    }
}
