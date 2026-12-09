package dev.nanochat

internal object OfflineBenchmarkPresentation {
    fun text(report: OfflineModelBenchmark.Report, engine: String, model: String, settings: String,
        stages: Map<String, NanoThinkingProbe.Stages> = emptyMap()) =
        buildString {
            appendLine("Model: $model ($engine)")
            appendLine("Zestaw: ${report.suiteId}; limit ${report.outputLimit} tokenów na próbę.")
            appendLine(settings)
            appendLine()
            appendLine("Trafność: ${report.score.passed}/${report.score.total}")
            report.byDomain.forEach { (domain, score) ->
                appendLine("• ${domain.label}: ${score.passed}/${score.total}")
            }
            appendLine()
            val latency = report.medianMs?.let { "$it ms" } ?: "brak ukończonych odpowiedzi"
            appendLine("Mediana czasu odpowiedzi: $latency.")
            appendLine("Mediana obejmuje tylko ukończone odpowiedzi, bez rozgrzewki. To nie jest pomiar tok/s.")
            val wrong = report.trials.count { it.outcome == OfflineModelBenchmark.Outcome.WRONG }
            val failures = report.trials.count { it.outcome == OfflineModelBenchmark.Outcome.ERROR }
            val timeouts = report.trials.count { it.outcome == OfflineModelBenchmark.Outcome.TIMEOUT }
            val skipped = report.trials.count { it.outcome == OfflineModelBenchmark.Outcome.NOT_RUN }
            appendLine("Błędne odpowiedzi: $wrong; błędy wykonania: $failures; przekroczenia czasu: $timeouts; bez próby: $skipped.")
            val categories = report.trials.mapNotNull { it.failure }.groupingBy { it }.eachCount()
            if (categories.isNotEmpty()) {
                appendLine("Przyczyny nieudanych wywołań: " +
                    categories.entries.joinToString("; ") { it.key.label + " (" + it.value + ")" } + ".")
            }
            if (stages.isNotEmpty()) {
                for (trial in report.trials) {
                    if (trial.outcome !in setOf(OfflineModelBenchmark.Outcome.ERROR, OfflineModelBenchmark.Outcome.TIMEOUT)) continue
                    val stage = stages[trial.caseId] ?: continue
                    val problem = if (trial.outcome == OfflineModelBenchmark.Outcome.ERROR) "błąd" else "limit czasu"
                    appendLine("• ${trial.caseId}: $problem; ${stage.render()}. Powtórz: /benchmark nano ${trial.caseId}")
                }
            }
            append("Aby porównać inny model, wybierz go w Ustawieniach i ponów /benchmark lokalny. " +
                "Porównuj wyniki tego samego zestawu i uwzględnij różnice ustawień silnika.")
        }
}
