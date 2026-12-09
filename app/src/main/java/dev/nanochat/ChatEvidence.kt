package dev.nanochat

/**
 * Labels about how a result was obtained, not factual endorsements.
 * The API accepts only structured app metadata and observed availability, never reply prose.
 */
internal object ChatEvidence {
    enum class Completion { PENDING, COMPLETE, PARTIAL, NO_RESULT }
    enum class Origin { CALCULATION, MODEL_DRAFT, OTHER }
    enum class Artifact { NOT_RECORDED, CHECKING, READABLE, UNAVAILABLE }
    enum class Label(val text: String) {
        CALCULATION("Policzono lokalnie"),
        DRAFT("Treść bez niezależnej weryfikacji"),
        PARTIAL("Wynik częściowy"),
        SAVED("Plik zapisany w tym projekcie"),
        MISSING("Nie można odczytać zapisanego pliku"),
    }

    /** At most two labels per result. Artifact presence never certifies content or completeness. */
    fun labels(completion: Completion, origin: Origin, artifact: Artifact = Artifact.NOT_RECORDED): List<Label> {
        if (completion == Completion.PENDING || completion == Completion.NO_RESULT) return emptyList()
        val provenance = when {
            completion == Completion.PARTIAL -> Label.PARTIAL
            origin == Origin.CALCULATION -> Label.CALCULATION
            origin == Origin.MODEL_DRAFT -> Label.DRAFT
            else -> null
        }
        val file = when (artifact) {
            Artifact.READABLE -> Label.SAVED
            Artifact.UNAVAILABLE -> Label.MISSING
            Artifact.CHECKING, Artifact.NOT_RECORDED -> null
        }
        return listOfNotNull(provenance, file)
    }
}
