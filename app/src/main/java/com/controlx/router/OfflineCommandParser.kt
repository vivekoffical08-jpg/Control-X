package com.controlx.router

import com.controlx.domain.ScrollDirection

internal sealed interface OfflineCommand {
    data class Call(val target: String) : OfflineCommand
    data class WhatsAppMessage(val recipient: String?, val message: String?) : OfflineCommand
    data class DraftSms(val recipient: String, val message: String?) : OfflineCommand
    data class DraftEmail(val recipient: String?, val subject: String?, val body: String?) : OfflineCommand
    data class MapsAction(val query: String, val navigate: Boolean) : OfflineCommand
    data class OpenCamera(val video: Boolean) : OfflineCommand
    data class CreateCalendarEvent(val title: String) : OfflineCommand
    data class OpenAppAndShareText(val appQuery: String, val text: String) : OfflineCommand
    data class OpenAppAndType(val appQuery: String, val text: String) : OfflineCommand
    data class OpenAppAndScroll(val appQuery: String, val direction: ScrollDirection) : OfflineCommand
}

internal object OfflineCommandParser {
    private val POLITE_PREFIX = Regex(
        """^(?:(?:hey|okay|ok)\s+(?:control\s*x|assistant)[,\s]+|(?:hey|okay|ok|please|can you|could you|would you)[,\s]+)+""",
        RegexOption.IGNORE_CASE,
    )

    private val PLACEHOLDER_MESSAGE = Regex(
        """^(?:some\s+message|a\s+message|message|something|text)$""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeSpokenCommand(raw: String): String =
        raw.trim()
            .trimEnd('.', '!', '?')
            .replace(POLITE_PREFIX, "")
            .trim()

    fun parse(rawCommand: String): OfflineCommand? {
        val cleaned = normalizeSpokenCommand(rawCommand)
        if (cleaned.isEmpty()) return null

        parseCall(cleaned)?.let { return it }
        parseWhatsApp(cleaned)?.let { return it }
        parseSms(cleaned)?.let { return it }
        parseEmail(cleaned)?.let { return it }
        parseMaps(cleaned)?.let { return it }
        parseCamera(cleaned)?.let { return it }
        parseCalendar(cleaned)?.let { return it }
        parseCompoundAppTask(cleaned)?.let { return it }
        return null
    }

    private fun parseCall(text: String): OfflineCommand.Call? {
        val english = Regex(
            """^(?:(?:make|place)\s+(?:a\s+)?(?:phone\s+)?call(?:\s+to)?|call(?:\s+to)?|dial(?:\s+to)?|phone|ring)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)
        if (english != null) {
            val target = english.groupValues[1].trim()
                .replace(Regex("""^(?:to|number)\s+""", RegexOption.IGNORE_CASE), "")
                .trim()
            if (target.isNotEmpty() && !target.equals("me", ignoreCase = true)) {
                return OfflineCommand.Call(target)
            }
        }
        val hindi = Regex(
            """^(.+?)\s+(?:को|ko)\s+(?:कॉल|call|फोन|phone)\s*(?:करो|लगाओ|karo|lagao)?$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)
        if (hindi != null) {
            val target = hindi.groupValues[1].trim()
            if (target.isNotEmpty()) return OfflineCommand.Call(target)
        }
        return null
    }

    private fun parseWhatsApp(text: String): OfflineCommand.WhatsAppMessage? {
        val openWa = Regex(
            """^(?:open|launch)\s+whatsapp(?:\s*,\s*|\s+)(?:and\s+then|and|then)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)
        if (openWa != null) {
            return parseWhatsAppClause(openWa.groupValues[1].trim())
        }

        Regex(
            """^(?:send\s+(?:a\s+)?whatsapp(?:\s+message)?\s+to|message|whatsapp)\s+(.+?)\s+(?:on\s+whatsapp\s+)?(?:saying|that|text|message|:)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.let {
            val recipient = it.groupValues[1].trim()
            val msg = cleanMessageBody(it.groupValues[2])
            if (recipient.isNotEmpty()) return OfflineCommand.WhatsAppMessage(recipient, msg)
        }

        Regex(
            """^(?:send\s+whatsapp(?:\s+message)?\s+to|message\s+on\s+whatsapp\s+to|whatsapp)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.let {
            val rest = it.groupValues[1].trim()
            if (!PLACEHOLDER_MESSAGE.matches(rest)) {
                return OfflineCommand.WhatsAppMessage(recipient = rest, message = null)
            }
        }

        Regex(
            """^send\s+(.+?)\s+(?:to\s+(.+?)\s+)?on\s+whatsapp$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.let {
            val msg = cleanMessageBody(it.groupValues[1])
            val recipient = it.groupValues[2].trim().takeIf { r -> r.isNotEmpty() }
            return OfflineCommand.WhatsAppMessage(recipient, msg)
        }

        return null
    }

    private fun parseWhatsAppClause(clause: String): OfflineCommand.WhatsAppMessage {
        Regex(
            """^(?:send|message|text|msg)\s+(?:a\s+message\s+to\s+|to\s+)?(.+?)\s+(?:saying|that|:)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(clause)?.let {
            return OfflineCommand.WhatsAppMessage(
                recipient = it.groupValues[1].trim(),
                message = cleanMessageBody(it.groupValues[2]),
            )
        }

        Regex(
            """^(?:type|write|send)\s+(.+?)\s+to\s+([a-z0-9 +._-]{2,40})$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(clause)?.let {
            return OfflineCommand.WhatsAppMessage(
                recipient = it.groupValues[2].trim(),
                message = cleanMessageBody(it.groupValues[1]),
            )
        }

        Regex(
            """^(?:type|write|send|say)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(clause)?.let {
            return OfflineCommand.WhatsAppMessage(
                recipient = null,
                message = cleanMessageBody(it.groupValues[1]),
            )
        }

        Regex(
            """^(?:message|text|msg|chat(?:\s+with)?|send\s+(?:a\s+)?message\s+to)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(clause)?.let {
            val recipient = it.groupValues[1].trim().takeIf { r -> !PLACEHOLDER_MESSAGE.matches(r) }
            return OfflineCommand.WhatsAppMessage(recipient = recipient, message = null)
        }

        return OfflineCommand.WhatsAppMessage(recipient = null, message = null)
    }

    private fun parseSms(text: String): OfflineCommand.DraftSms? {
        val normalized = Regex(
            """^(?:open|launch)\s+(?:the\s+)?messages(?:\s*,\s*|\s+)(?:and\s+then|and|then)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.groupValues?.get(1)?.trim() ?: text

        Regex(
            """^(?:send\s+(?:an?\s+)?(?:sms|text(?:\s+message)?)\s+to|(?:sms|text)\s+to|text)\s+(.+?)\s+(?:saying|that|:)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(normalized)?.let {
            return OfflineCommand.DraftSms(it.groupValues[1].trim(), cleanMessageBody(it.groupValues[2]))
        }

        Regex(
            """^(?:send\s+(?:an?\s+)?(?:sms|text(?:\s+message)?)\s+to|(?:sms|text)\s+to)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(normalized)?.let {
            return OfflineCommand.DraftSms(it.groupValues[1].trim(), null)
        }
        return null
    }

    private fun parseEmail(text: String): OfflineCommand.DraftEmail? {
        val bodyText = Regex(
            """^(?:open|launch)\s+(?:the\s+)?(?:gmail|email|mail)(?:\s*,\s*|\s+)(?:and\s+then|and|then)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.groupValues?.get(1)?.trim() ?: text

        Regex(
            """^(?:send|write|compose|draft)\s+(?:an?\s+)?(?:e-?mail|mail)(?:\s+to\s+([^\s]+@[^\s]+))?(?:\s+(?:about|subject)\s+(.+?))?(?:\s+(?:saying|body)\s+(.+))?$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(bodyText)?.let {
            val recipient = it.groupValues[1].trim().takeIf { r -> r.isNotEmpty() }
            val subject = it.groupValues[2].trim().takeIf { s -> s.isNotEmpty() }
            val body = it.groupValues[3].trim().takeIf { b -> b.isNotEmpty() }
            if (recipient != null || subject != null || body != null) {
                return OfflineCommand.DraftEmail(recipient, subject, body)
            }
        }
        return null
    }

    private fun parseMaps(text: String): OfflineCommand.MapsAction? {
        Regex(
            """^(?:open|launch)\s+(?:google\s+)?maps(?:\s*,\s*|\s+)(?:and\s+then|and|then)\s+(?:(navigate|directions|go)\s+to|(?:search(?:\s+for)?|find))\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.let {
            val navigate = it.groupValues[1].isNotEmpty()
            return OfflineCommand.MapsAction(it.groupValues[2].trim(), navigate)
        }

        Regex(
            """^(?:navigate|directions|get\s+directions|take\s+me)\s+to\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.let {
            return OfflineCommand.MapsAction(it.groupValues[1].trim(), navigate = true)
        }
        return null
    }

    private fun parseCamera(text: String): OfflineCommand.OpenCamera? {
        return when {
            text.matches(Regex("""^(?:(?:open\s+camera(?:\s+and)?\s+)?take\s+(?:a\s+)?(?:photo|picture|selfie)|open\s+camera)$""", RegexOption.IGNORE_CASE)) ->
                OfflineCommand.OpenCamera(video = false)
            text.matches(Regex("""^(?:(?:open\s+(?:video\s+)?camera(?:\s+and)?\s+)?record\s+(?:a\s+)?video|open\s+video\s+camera)$""", RegexOption.IGNORE_CASE)) ->
                OfflineCommand.OpenCamera(video = true)
            else -> null
        }
    }

    private fun parseCalendar(text: String): OfflineCommand.CreateCalendarEvent? {
        Regex(
            """^(?:(?:add|create|schedule|set)\s+(?:a\s+)?(?:calendar\s+event|event|meeting|reminder)(?:\s+(?:for|titled|called|to))?\s+|remind\s+me\s+to\s+)(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)?.let {
            val title = it.groupValues[1].trim()
            if (title.isNotEmpty()) return OfflineCommand.CreateCalendarEvent(title)
        }
        return null
    }

    private fun parseCompoundAppTask(text: String): OfflineCommand? {
        val match = Regex(
            """^(?:open|launch)\s+(?:the\s+)?(.+?)(?:\s*,\s*|\s+)(?:and\s+then|and|then)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text) ?: return null

        val app = match.groupValues[1].trim()
        val action = match.groupValues[2].trim()
        if (app.isEmpty() || action.isEmpty()) return null

        Regex("""^scroll\s+(up|down|left|right)$""", RegexOption.IGNORE_CASE)
            .matchEntire(action)?.let { scroll ->
                val direction = when (scroll.groupValues[1].lowercase()) {
                    "up" -> ScrollDirection.UP
                    "left" -> ScrollDirection.LEFT
                    "right" -> ScrollDirection.RIGHT
                    else -> ScrollDirection.DOWN
                }
                return OfflineCommand.OpenAppAndScroll(app, direction)
            }

        Regex("""^(?:share|send)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .matchEntire(action)?.let { share ->
                val msg = cleanMessageBody(share.groupValues[1]) ?: share.groupValues[1].trim()
                return OfflineCommand.OpenAppAndShareText(app, msg)
            }

        Regex("""^(?:type|write)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .matchEntire(action)?.let { type ->
                val msg = cleanMessageBody(type.groupValues[1]) ?: type.groupValues[1].trim()
                return OfflineCommand.OpenAppAndType(app, msg)
            }

        return null
    }

    private fun cleanMessageBody(raw: String): String? {
        val trimmed = raw.trim().trim('"', '\'')
        if (trimmed.isEmpty() || PLACEHOLDER_MESSAGE.matches(trimmed)) return null
        return trimmed
    }
}
