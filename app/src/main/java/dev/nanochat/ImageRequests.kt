package dev.nanochat

/** Explicit image intent only. Questions and negative requests must never start inference. */
internal object ImageRequests {
    private val slash = Regex("""(?iu)^/(?:obraz-en|image-en|obraz|image)(?:\s+|$)""")
    private val request = Regex(
        """(?iu)^\s*(?:(?:auroro|aurora)[,!]?\s+)?(?:(?:proszę|prosze),?\s+)?(?:(?:czy\s+)?możesz\s+(?:mi\s+)?)?(?:wygeneruj(?:\s+mi)?|wygenerować(?:\s+mi)?|stwórz(?:\s+mi)?|zrób(?:\s+mi)?|przygotuj(?:\s+mi)?|daj(?:\s+mi)?|poproszę\s+o|chcę)\s+(?:now(?:e|y|ą)\s+)?(?:zdjęci(?:e|a)|fotografi(?:ę|e)|obraz(?:ek|u)?|grafik(?:ę|e)|ilustracj(?:ę|e)|rysunek|portret)(?=\s|[:.,!?]|$)"""
    )
    private val draw = Regex("""(?iu)^\s*(?:(?:auroro|aurora)[,!]?\s+)?(?:proszę,?\s+)?narysuj(?:\s+mi)?(?=\s|[:.,!?]|$)""")
    fun isVerbatim(text: String): Boolean = Regex("""(?iu)^/(?:obraz-en|image-en)(?:\s+|$)""").containsMatchIn(text.trimStart())
    fun prompt(text: String): String? {
        val t = text.trim()
        val first = slash.find(t) ?: request.find(t) ?: draw.find(t) ?: return null
        if (isVerbatim(t)) return t.substring(first.range.last + 1).trim()
        val description = t.substring(first.range.last + 1).trimStart(' ', ':', ',', '\n', '?', '.', '!').trim()
        if (Regex("(?iu)^(ekranu|zrzutu ekranu)\\b").containsMatchIn(description)) return null
        if (description.isBlank()) return description
        val style = when {
            Regex("(?iu)(zdjęci|fotografi)").containsMatchIn(first.value) -> "A photograph of: "
            Regex("(?iu)(ilustracj|rysunek|narysuj)").containsMatchIn(first.value) -> "An illustration of: "
            first.value.contains("portret", ignoreCase = true) -> "A portrait of: "
            else -> ""
        }
        return style + description
    }
}
