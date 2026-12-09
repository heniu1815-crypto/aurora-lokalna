package dev.nanochat

/** An evidence list is useful, but it does not answer an explicitly requested conclusion. */
internal object MissionDraftCompleteness {
    const val PARTIAL = "Zebrano źródła i dane, ale nie przygotowano żądanego opracowania. To wynik częściowy."
    private val synthesis = portableWordRegex(
        """\b(?:odpowiedz|podsumuj|opracuj|wyciągnij|uzasadnij|wyjaśnij|oceń|zarekomenduj|wniosk\p{L}*|rekomendac\p{L}*|syntez\p{L}*)\b""",
    )
    private val literal = portableWordRegex(
        """^(?:zwróć|wypisz|zestaw|pokaż|podaj)\s+(?:tylko\s+)?(?:cytaty|fragmenty|źródła|dane|listę(?!\s+wniosk))\b""",
    )
    fun needsSynthesis(deliverable: String, networkSources: Boolean): Boolean =
        synthesis.containsMatchIn(deliverable) || networkSources && !literal.containsMatchIn(deliverable.trim())
}
