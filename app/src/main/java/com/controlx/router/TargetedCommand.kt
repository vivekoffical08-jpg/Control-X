package com.controlx.router

internal data class TargetedCommand(val app: String, val query: String, val playback: Boolean) {
    companion object {
        private val openThenAct = Regex(
            """(?:open|launch)\s+(?:the\s+)?(.+?)(?:\s*,\s*|\s+)(?:and\s+then|and|then)\s+(play|search(?:\s+for)?|find)\s+(.+)""",
            RegexOption.IGNORE_CASE,
        )
        private val playInApp = Regex("""play\s+(.+?)\s+(?:on|in)\s+(.+)""", RegexOption.IGNORE_CASE)

        fun parse(command: String): TargetedCommand? {
            val text = command.trim().trimEnd('.', '!', '?')
                .replaceFirst(Regex("""^please[,\s]+""", RegexOption.IGNORE_CASE), "")
            openThenAct.matchEntire(text)?.let {
                val (app, verb, query) = it.destructured
                return TargetedCommand(app.trim(), query.trim(), verb.equals("play", true))
            }
            playInApp.matchEntire(text)?.let {
                val (query, app) = it.destructured
                return TargetedCommand(app.trim(), query.trim(), true)
            }
            return null
        }
    }
}
