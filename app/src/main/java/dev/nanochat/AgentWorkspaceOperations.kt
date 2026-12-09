package dev.nanochat

import org.json.JSONObject

/** Typed local agent operations, with exact input-file scoping and no external side effects. */
internal enum class AgentWorkspaceOperation(
    val slash: String, val tool: String, val title: String, val filePrefix: String,
) {
    DATA("/analiza-danych", "analyze_dataset", "Pracownia danych", "Aurora-analiza"),
    CHECKLIST("/kontrola-wymagan", "check_requirements", "Kontrola wymagań", "Aurora-kontrola");

    fun canonical(input: String): String {
        require(input.length in 2..INPUT_LIMIT) { "Brakuje parametrów narzędzia. Wybierz pliki w panelu $title." }
        return when (this) {
            DATA -> DataAgentTool.canonical(input)
            CHECKLIST -> ChecklistAgentTool.canonical(input)
        }.also { require(it.length <= INPUT_LIMIT) { "Skróć listę plików lub nazwy kolumn." } }
    }

    fun files(input: String): List<String> = when (this) {
        DATA -> DataAgentTool.files(input)
        CHECKLIST -> ChecklistAgentTool.files(input)
    }

    fun authorize(input: String, request: String) {
        require(files(input).all { filename ->
            // Reject suffix matches such as 'a.csv' inside 'dane-a.csv'. Literal exact names, no fuzzy matching.
            Regex("(?<![\\p{L}\\p{N}_.-])" + Regex.escape(filename) + "(?![\\p{L}\\p{N}_.-])")
                .containsMatchIn(request)
        }) { "Użyj dokładnych nazw wszystkich plików wskazanych w poleceniu albo wybierz je w Narzędziach." }
    }

    fun run(input: String, read: (String) -> String): String = when (this) {
        DATA -> DataAgentTool.run(input, read)
        CHECKLIST -> ChecklistAgentTool.run(input, read)
    }.also { require(it.isNotBlank() && it.length <= 12_000) { "Raport przekracza limit narzędzia." } }

    fun caption(input: String): String = "$title · " + files(input).joinToString(", ")

    companion object {
        const val INPUT_LIMIT = 800
        const val PARTIAL = "> Wynik częściowy:"
        fun fromSlash(command: String): AgentWorkspaceOperation? = entries.firstOrNull {
            it.slash.equals(command, true) || it == CHECKLIST && command.equals("/kontrola-wymagań", true)
        }
        fun fromTool(name: String): AgentWorkspaceOperation? = entries.firstOrNull { it.tool == name }
        fun hasPartial(report: String): Boolean = report.lineSequence().any { it.startsWith(PARTIAL) }

        /** A form request inside /plan or /zadanie expands locally to analysis plus PDF. */
        fun recipe(goal: String): Pair<AgentWorkspaceOperation, String>? {
            val text = goal.trim()
            val command = text.takeWhile { !it.isWhitespace() }
            val operation = fromSlash(command) ?: return null
            return operation to operation.canonical(text.drop(command.length).trim())
        }

        /** Explicit profile intent; comparisons and grouping need exact choices from the user or a validated plan. */
        fun nativeProfile(text: String): String? {
            val match = Regex("""(?iu)^(?:sprawdź jakość danych w|przeanalizuj jakość danych w|zrób audyt danych w|sprofiluj(?: plik)?)\s+["„“]?([^/\\:"„”\r\n]{1,93}\.csv)["”]?$""")
                .matchEntire(text.trim()) ?: return null
            return DATA.canonical(JSONObject().put("op", "profile").put("source", match.groupValues[1].trim()).toString())
        }
    }
}
