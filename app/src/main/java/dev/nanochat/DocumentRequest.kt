package dev.nanochat

/** Explicit requests for a new file, rather than a mention of its format. */
data class DocumentRequest(val format: ExportFormat, val brief: String) {
    companion object {
        private const val VERB = "zbuduj|stwórz|stworz|utwórz|utworz|zrób|zrob|napisz|przygotuj|wygeneruj|opracuj|sporządź|sporzadz|zapisz|eksportuj|wyeksportuj"
        private const val FORMATS = "pdf|docx|xlsx|csv|md|txt|html"
        private const val INTRO = """(?iu)^(?:proszę,?\s+)?(?:$VERB)\s+(?:mi\s+)?(?:w\s+Aurorze\s+)?"""
        private const val OUTPUT = """(?:(?:w|jako|do)\s+(?:formacie\s+|pliku\s+)?)?(?:(?:nowy|gotowy|prawdziwy|lokalny|statyczny|samodzielny|jednostronicowy|pusty)\s+){0,3}(?:(?:plik|dokument|artefakt|raport|podgląd)\s+)?"""
        private val prefix = Regex("""$INTRO$OUTPUT($FORMATS)(?:\s*[:.–—-]\s*|\s+)(\S[\s\S]*)$""")
        private val suffix = Regex("""$INTRO(.+?)\s+(?:w|jako|do)\s+(?:formacie\s+|pliku\s+)?($FORMATS)(?:\s*[:–—-]\s*(\S[\s\S]*)|[.!]?)$""", RegexOption.DOT_MATCHES_ALL)
        private val artifact = Regex("""$INTRO(?:(?:nowy|gotowy|prawdziwy|lokalny|statyczny|samodzielny)\s+){0,3}artefakt(?:\s*[:–—-]\s*|\s+)(\S[\s\S]*)$""")
        private const val EN_INTRO = """(?i)^(?:please,?\s+)?(?:create|make|write|generate|prepare|export)\s+(?:me\s+)?"""
        private val enPrefix = Regex("""$EN_INTRO(?:an?\s+|the\s+)?(?:new\s+|static\s+|local\s+)?($FORMATS)(?:\s+(?:file|document|report|artifact))?(?:\s*[:–—-]\s*|\s+)(\S[\s\S]*)$""")
        private val enSuffix = Regex("""$EN_INTRO(.+?)\s+(?:as|in|to)\s+(?:an?\s+|the\s+)?($FORMATS)(?:\s+(?:file|document|format))?(?:\s*[:–—-]\s*(\S[\s\S]*)|[.!]?)$""", RegexOption.DOT_MATCHES_ALL)
        private val enNoExport = portableWordRegex("""\b(?:(?:do not|don't|don’t|never)\s+(?:create|save|generate|export)\s+(?:an?\s+|any\s+|the\s+)?(?:file|document|artifact|pdf|csv|html)|without\s+(?:creating|saving|generating)\s+(?:an?\s+|any\s+|the\s+)?(?:file|document|artifact|pdf|csv|html))\b""")
        private val enTechnical = portableWordRegex("""^(?:(?:an?|the)\s+)?(?:pdf\s+|html\s+|csv\s+)?(?:editor|reader|viewer|converter|parser|library|program|app(?:lication)?|javascript|interactive)\b""")
        private val enInteractive = portableWordRegex("""\b(?:interactive\s+(?:preview|artifact|page|form|counter|dashboard|app)|when\s+(?:clicked|you click)|on\s+click)\b""")
        private val technical = portableWordRegex("""^(?:editor|edytor|czytnik|konwerter|parser|bibliotek\p{L}*|poradnik\s+(?:o|jak)|aplikacj\p{L}*|program\p{L}*)\b""")
        private val noExport = portableWordRegex("""\b(?:bez\s+(?:zapisu\s+(?:pliku|dokumentu)|(?:tworzenia|generowania)\s+pliku)|nie\s+(?:zapisuj|twórz|generuj)\s+(?:żadnego\s+)?(?:pliku|dokumentu|artefaktu|pdf|csv|html))\b""")
        // The WebView is an inert document renderer, not a runner for model-written apps.
        private val interactive = portableWordRegex("""\b(?:interaktyw(?:ny|ną|ne)\s+(?:podgląd|licznik|artefakt|stronę|formularz|element\p{L}*)|po\s+kliknięciu|przycisk\p{L}*[^.!?\n]{0,80}\b(?:zwiększ\p{L}*|reset\p{L}*|zmieni\p{L}*|uruchom\p{L}*))\b""")

        fun needsInteractivePreview(brief: String): Boolean =
            interactive.containsMatchIn(brief) || enInteractive.containsMatchIn(brief)

        fun parse(input: String, allowNatural: Boolean = true): DocumentRequest? {
            val text = input.trim()
            if (text.startsWith('/')) {
                val command = text.takeWhile { !it.isWhitespace() }
                val format = when (command.lowercase()) {
                    "/artefakt" -> ExportFormat.HTML
                    else -> ExportFormat.entries.firstOrNull { it.ext.equals(command.drop(1), true) && it != ExportFormat.HTML }
                        // Preserve the existing /html alias.
                        ?: ExportFormat.HTML.takeIf { command.equals("/html", true) }
                } ?: return null
                return DocumentRequest(format, text.drop(command.length).trim())
            }
            if (!allowNatural || noExport.containsMatchIn(text) || enNoExport.containsMatchIn(text)) return null
            val direct = prefix.matchEntire(text)
            val (ext, brief) = direct?.let { it.groupValues[1] to it.groupValues[2] }
                ?: suffix.matchEntire(text)?.let {
                    it.groupValues[2] to listOf(it.groupValues[1], it.groupValues[3]).filter(String::isNotBlank).joinToString(": ")
                }
                ?: artifact.matchEntire(text)?.let { "html" to it.groupValues[1] }
                ?: enPrefix.matchEntire(text)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: enSuffix.matchEntire(text)?.let {
                    it.groupValues[2] to listOf(it.groupValues[1], it.groupValues[3]).filter(String::isNotBlank).joinToString(": ")
                }
                ?: return null
            if (technical.containsMatchIn(brief) || enTechnical.containsMatchIn(brief)) return null
            return DocumentRequest(checkNotNull(ExportFormat.fromName(ext)), brief.trim())
        }
    }
}

object LocalInferenceRecovery {
    fun isComputeFailure(message: String?): Boolean = message.orEmpty().contains("5-COMPUTE_ERROR", ignoreCase = true)
    fun maxOutput(limit: Int, input: Int, requested: Int): Int {
        val remaining = limit.toLong() - input - 128
        require(input >= 0 && remaining >= 128 && requested > 0) {
            "Polecenie nie mieści się w kontekście modelu. Skróć je i spróbuj ponownie."
        }
        return minOf(requested.toLong(), remaining).toInt()
    }
}
