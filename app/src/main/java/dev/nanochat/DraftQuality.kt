package dev.nanochat

internal enum class DraftProblem(val correction: String) {
    EMPTY("Poprzedni wynik był pusty. Zwróć samą treść dokumentu."),
    META("Zwróć gotową treść, bez bloków kodu, znaczników narzędzi ani odpowiedzi zastępczej."),
    ARTIFACT("Zwróć dokument w statycznym Markdown, zaczynając od nagłówka i dodając właściwą treść. Nie opisuj utworzenia pliku, tylko przygotuj jego zawartość."),
    TABLE("Zwróć prostokątny CSV: nagłówek i co najmniej jeden rekord, jeden separator, jednakowa liczba kolumn."),
}

/** Structural checks are deterministic. They do not certify the factual correctness of generated prose. */
internal object DraftQuality {
    private val fakeDraft = portableWordRegex("""^(?:oto\s+(?:podgląd|plik)|(?:(?:zapisano|gotowe|utworzyłem|zapisałam)\b)[^\n]{0,80}\b(?:plik|podgląd)|nie mogę\s+(?:zapisać|utworzyć|stworzyć|wygenerować)\s+(?:pliku|dokumentu|artefaktu))\b""")
    private val artifactHeading = Regex("""^#{1,6}\s+\S.*$""")

    fun problem(body: String, format: ExportFormat): DraftProblem? {
        val text = body.trim()
        if (text.isEmpty()) return DraftProblem.EMPTY
        if (text.startsWith("```") || text.startsWith("~~~") ||
            Regex("""(?i)</?(?:tool|tool_call|function_call)(?:\s|>|/)""").containsMatchIn(text) ||
            fakeDraft.containsMatchIn(text)) return DraftProblem.META
        if (format == ExportFormat.HTML) {
            val lines = text.lineSequence().filter(String::isNotBlank).take(2).toList()
            if (lines.size < 2 || !artifactHeading.matches(lines[0])) return DraftProblem.ARTIFACT
        }
        if (format.table) {
            val rows = runCatching { OfficeFiles.rows(text, input = OfficeTableInput.CSV) }.getOrNull()
            if (rows == null || rows.size < 2 || rows[0].size < 2 || rows[0].any(String::isBlank) ||
                rows.drop(1).none { row -> row.any(String::isNotBlank) }) return DraftProblem.TABLE
        }
        return null
    }

    /** At most one local corrective generation, always checked by the same rule. */
    suspend fun pass(
        first: String, format: ExportFormat, allowRepair: Boolean, repair: suspend (DraftProblem) -> String,
    ): Pair<String, Boolean> {
        val issue = problem(first, format) ?: return first to false
        check(allowRepair) { issue.correction }
        val corrected = repair(issue)
        check(problem(corrected, format) == null) { "Poprawiony szkic nadal nie przeszedł sprawdzenia formatu." }
        return corrected to true
    }
}
