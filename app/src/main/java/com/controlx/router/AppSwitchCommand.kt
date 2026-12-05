package com.controlx.router

/** Extract a launch target without turning an in-app task into an app launch. */
internal object AppSwitchCommand {
    private val prefix = Regex(
        """^(?:(?:hey|okay|ok)[,\s]+)?(?:(?:can|could|would) you\s+)?(?:please\s+)?(?:open|launch|go to|switch to|now)\s+(?:the\s+)?(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val hindi = Regex("""^(?:अब\s+|ab\s+)?(.+?)\s+(?:को\s+|ko\s+)?(?:खोलो|खोल दो|khol do|kholo)$""", RegexOption.IGNORE_CASE)
    private val compound = Regex("""\s+(?:and|then|aur|और|फिर)\s+|[,;]""", RegexOption.IGNORE_CASE)

    fun target(command: String): String? {
        val text = command.trim().trimEnd('.', '?', '!', '।')
        val match = prefix.matchEntire(text) ?: hindi.matchEntire(text) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() && !compound.containsMatchIn(it) }
    }
}
