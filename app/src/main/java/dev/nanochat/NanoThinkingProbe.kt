package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Fixed, local diagnostic. Never stores request/response text or exception messages. */
internal object NanoThinkingProbe {
    const val COMMAND = "/benchmark nano"
    const val SYSTEM = "Rozwiązuj samodzielne zadania po polsku. Zwróć dokładnie format wskazany w poleceniu."
    data class Variant(val thinking: Boolean, val streaming: Boolean, val limit: Int) {
        val label: String get() = "${if (thinking) "myślenie wł." else "myślenie wył."}, " +
            "${if (streaming) "strumień" else "jednorazowo"}, limit $limit"
    }
    fun fixture(id: String): OfflineModelBenchmark.Case? = OfflineModelBenchmark.cases.singleOrNull { it.id == id }

    /** Signals indicate delivery, not correctness. No model content is retained by this observer. */
    data class Stages(var thought: Boolean = false, var answer: Boolean = false, var sdkCode: Int? = null) {
        fun observe(hasThought: Boolean, hasAnswer: Boolean) {
            thought = thought || hasThought
            answer = answer || hasAnswer
        }

        fun render(): String = "sygnał myślenia: ${if (thought) "tak" else "nie"}; " +
            "sygnał odpowiedzi: ${if (answer) "tak" else "nie"}" +
            (sdkCode?.let { "; kod SDK: $it" } ?: "")
    }

    val variants = listOf(
        Variant(false, true, 256), Variant(true, true, 256), Variant(true, false, 256),
        Variant(true, true, 1024), Variant(true, false, 1024),
    )
    enum class Status(val label: String) {
        MATCH("poprawna"), WRONG("niepoprawna"), EMPTY("brak odpowiedzi końcowej"),
        TIMEOUT("przekroczono czas"), ERROR("błąd wykonania"),
    }
    data class Failure(val sdkCode: Int?, val label: String, val stop: Boolean = false)
    data class Sample(val variant: Variant, val status: Status, val thoughtMs: Long?, val finalMs: Long?,
        val elapsedMs: Long, val failure: Failure?)
    data class Report(val samples: List<Sample>) {
        fun render(caseId: String = "czas"): String = buildString {
            appendLine("Diagnostyka Nano: myślenie i strumień ($caseId)")
            appendLine("To samo zadanie syntetyczne. Bez narzędzi, historii i sieci.")
            appendLine("Jednorazowo: etap myślenia i odpowiedź są widoczne dopiero po zakończeniu.")
            for (s in samples) {
                val thought = s.thoughtMs?.let { if (s.variant.streaming) "$it ms" else "tak" } ?: "nie odebrano"
                val final = s.finalMs?.let { if (s.variant.streaming) "$it ms" else "tak" } ?: "nie odebrano"
                appendLine("• ${s.variant.label}: ${s.status.label} (${s.elapsedMs} ms); myślenie: $thought; odpowiedź: $final." +
                    (s.failure?.let { " ${it.label}${it.sdkCode?.let { code -> " (kod $code)" }.orEmpty()}." }.orEmpty()))
            }
            if (samples.size < variants.size) appendLine("Pozostałe próby pominięto z powodu stanu usługi.")
            append("Zapisano tylko metryki, bez treści modelu i komunikatów SDK.")
        }
    }

    suspend fun run(
        elapsedMs: () -> Long,
        timeoutMs: Long = 22_000,
        caseId: String = "czas",
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        classify: (Exception) -> Failure,
        invoke: suspend (Variant, onSignal: (thought: Boolean, answer: Boolean) -> Unit) -> String,
    ): Report {
        val fixture = requireNotNull(fixture(caseId))
        val samples = mutableListOf<Sample>()
        for ((i, variant) in variants.withIndex()) {
            onProgress(i + 1, variants.size)
            val start = elapsedMs()
            fun elapsed() = (elapsedMs() - start).coerceAtLeast(0)
            var thought: Long? = null
            var final: Long? = null
            var failure: Failure? = null
            val status = try {
                withTimeoutOrNull(timeoutMs) {
                    val answer = invoke(variant) { gotThought, gotAnswer ->
                        if (gotThought && thought == null) thought = elapsed()
                        if (gotAnswer && final == null) final = elapsed()
                    }
                    when {
                        answer.isBlank() -> Status.EMPTY
                        fixture.matches(answer) -> Status.MATCH
                        else -> Status.WRONG
                    }
                } ?: Status.TIMEOUT
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = classify(e)
                Status.ERROR
            }
            samples += Sample(variant, status, thought, final, elapsed(), failure)
            if (failure?.stop == true) break
        }
        return Report(samples)
    }
}
