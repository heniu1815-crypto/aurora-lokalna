package dev.nanochat

/** Recognizes user-authored commands only. Never interprets model, web or attachment text. */
internal sealed interface ChatIntent {
    data class Plan(val goal: String, val execute: Boolean) : ChatIntent
    data class WebDraft(val query: String) : ChatIntent
    data class ExportReply(val format: ExportFormat) : ChatIntent
    data object Offers : ChatIntent
    data object Extract : ChatIntent
}

internal object ChatIntentRouter {
    private val offers = Regex("""^(?:porownaj|zestaw)\s+(?:(?:mi|te|zalaczone|te trzy|te dwie|dwie|trzy)\s+)*ofert(?:y|e)(?:$|[ .!?])""")
    private val extract = Regex("""^(?:(?:odczytaj|wyciagnij|wydobadz|przepisz|rozpoznaj)\s+(?:(?:mi|caly|ten|tylko)\s+)*(?:tekst(?:\s+(?:z|ze)\s+(?:(?:tego|tej|zalaczonego|zalaczonej)\s+)?(?:skanu|zdjecia|pliku|dokumentu|zalacznika|pdf))?|zalacznik|skan)|zrob\s+ocr)[.!]?$""")
    private val reply = Regex("""^(?:zapisz|eksportuj|wyeksportuj)(?:\s+mi)?\s+(?:(?:ta|te|ostatnia|swoja|twoja|powyzsza)\s+)?odpowiedz\s+(?:jako|do|w)\s+(?:pliku\s+|formacie\s+)?(pdf|word|docx|excel|xlsx|html|csv|txt|md|markdown)[.!]?$""")
    private val plan = Regex("""^(?:tylko\s+)?(?:zaplanuj|rozplanuj)(?:\s+(?:mi|to))?(?:\s*[:–—-]\s*|\s+)(.+)$""", RegexOption.IGNORE_CASE)
    private val task = Regex("""^(?:zaplanuj\s+i\s+wykonaj|wykonaj\s+zadanie)(?:\s*[:–—-]\s*|\s+)(.+)$""", RegexOption.IGNORE_CASE)
    private val web = Regex("""^(?:wyszukaj|poszukaj|znajdz|sprawdz)\s+(?:mi\s+)?(?:w\s+internecie|w\s+sieci|online)(?:\s*[:–—-]\s*|\s+)(.+)$""")
    private val noWeb = Regex("""\b(?:bez internetu|nie wyszukuj|nie szukaj|nie wchodz|bez sieci|nie uzywaj internetu)\b""")
    private val noRun = Regex("""\b(?:nie wykonuj|nie uruchamiaj|nie rob|bez wykonywania|tylko plan)\b""")
    private val negativeOffers = Regex("""\b(?:nie porownuj|nie generuj|nie rob|bez pdf)\b""")
    private val otherOutput = Regex("""\b(?:jako|do|w)\s+(?:formacie\s+)?(?:xlsx|excel|txt|docx|word|csv|html)\b""")
    private val namedLocalOffers = Regex("""^(?:porownaj|zestaw)\s+(?:mi\s+)?(?:te|zalaczone|te trzy|te dwie|dwie|trzy)\s+oferty\b""")
    private val negativeExtract = Regex("""\b(?:nie odczytuj|nie przepisuj|nie analizuj)\b""")

    fun resolve(input: String, attachments: Boolean = false): ChatIntent? {
        val value = input.trim()
        if (value.isEmpty() || value.startsWith('/') || value.length > 6000) return null
        val normalized = NavigationCatalog.normalize(value)
        if (!attachments) {
            val mapping = mapOf("word" to "docx", "excel" to "xlsx", "markdown" to "md")
            reply.matchEntire(normalized)?.groupValues?.get(1)?.let {
                ExportFormat.fromName(mapping[it] ?: it)?.let { f -> return ChatIntent.ExportReply(f) }
            }
            if (!noRun.containsMatchIn(normalized)) task.matchEntire(value)?.let { m ->
                return ChatIntent.Plan(m.groupValues[1].trim(), true)
            }
            plan.matchEntire(value)?.let { m -> return ChatIntent.Plan(m.groupValues[1].trim(), false) }
            val webPrefix = web.matchEntire(normalized)
            if (webPrefix != null && !noWeb.containsMatchIn(normalized)) {
                // Capture original Polish query, not the normalized match used for recognition.
                val original = Regex("""(?iu)^(?:wyszukaj|poszukaj|znajdź|znajdz|sprawdź|sprawdz)\s+(?:mi\s+)?(?:w\s+internecie|w\s+sieci|online)(?:\s*[:–—-]\s*|\s+)(.+)$""").matchEntire(value)
                if (original != null) return ChatIntent.WebDraft(original.groupValues[1].trim())
            }
        }
        // Existing colon syntax is handled by the legacy explicit command, not here.
        if (offers.containsMatchIn(normalized) && !negativeOffers.containsMatchIn(normalized) &&
            !otherOutput.containsMatchIn(normalized) && !noRun.containsMatchIn(normalized) &&
            (attachments || namedLocalOffers.containsMatchIn(normalized) ||
                normalized.matches(Regex("""^(?:porownaj|zestaw)\s+oferty[.!]?$""")))) return ChatIntent.Offers
        if (!noRun.containsMatchIn(normalized) && !negativeExtract.containsMatchIn(normalized) &&
            extract.matches(normalized)) return ChatIntent.Extract
        return null
    }
}
