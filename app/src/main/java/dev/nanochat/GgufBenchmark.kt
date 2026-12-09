package dev.nanochat

import java.util.Locale

internal data class GgufPhaseStats(
    val promptTokens: Long,
    val prefillNs: Long,
    val decodeEvals: Long,
    val decodeNs: Long,
) {
    val prefillRate get() = rate(promptTokens, prefillNs)
    val decodeRate get() = rate(decodeEvals, decodeNs)

    companion object {
        private fun rate(events: Long, durationNs: Long) =
            if (events > 0 && durationNs > 0) events.toDouble() * 1_000_000_000 / durationNs else null
        fun fromNative(values: LongArray) = if (values.size == 4 && values.all { it >= 0L }) {
            GgufPhaseStats(values[0], values[1], values[2], values[3])
        } else null
    }
}
internal enum class GgufBenchMode(val label: String, val persistent: Boolean, val experimental: Boolean = false) {
    REUSED("Stała pula", true),
    DISPOSABLE("Pula odtwarzana", false),
    BASELINE("CPU standardowy", true),
    OPT_IN("CPU z opcją KleidiAI", true, true),
}

internal object GgufBenchProtocol {
    // A mirror sequence balances ordering effects without doubling simultaneous model memory.
    val order = listOf(GgufBenchMode.REUSED, GgufBenchMode.DISPOSABLE,
        GgufBenchMode.DISPOSABLE, GgufBenchMode.REUSED)
    val kernelOrder = listOf(GgufBenchMode.BASELINE, GgufBenchMode.OPT_IN,
        GgufBenchMode.OPT_IN, GgufBenchMode.BASELINE)
    const val nMax = 96
    const val request = "Wypisz w jednej linii kolejno liczby od 1 do 400, oddzielone pojedynczym przecinkiem. Nie dodawaj wstępu ani podsumowania."
    const val system = "Wykonuj instrukcje. Nie kończ listy przedwcześnie."

    fun summarize(samples: List<Sample>): String {
        val sampleOrder = samples.map { it.mode }
        require(sampleOrder == order || sampleOrder == kernelOrder)
        val lines = sampleOrder.distinct().map { mode ->
            val runs = samples.filter { it.mode == mode }
            val prefix = average(runs.mapNotNull { it.phases.prefillRate })
            val decode = average(runs.mapNotNull { it.phases.decodeRate })
            val ttft = average(runs.mapNotNull { it.ttftMs?.toDouble() })
            val tokens = runs.joinToString("/") { it.phases.decodeEvals.toString() }
            "${mode.label}: ${fmt(prefix)} t/s wejście, ${fmt(decode)} t/s generowanie, pierwszy tekst ${fmt(ttft)} ms. Próbki decode: $tokens."
        }
        val paired = samples.minOf { it.phases.decodeEvals } >= 32L &&
            samples.map { it.phases.decodeEvals }.distinct().size == 1
        val note = if (!paired) "Nierówne lub zbyt krótkie odpowiedzi. Nie wyciągaj wniosków z tego porównania."
            else if (samples.map { it.digest }.distinct().size != 1) "Odpowiedzi się różniły. To pomiar szybkości, nie test równoważności."
            else "Długość i tekst były takie same w obu wariantach."
        return (lines + note).joinToString("\n")
    }

    fun qualifyKernels(samples: List<Sample>): Boolean {
        if (samples.map { it.mode } != kernelOrder || samples.any { it.phases.decodeEvals < 64L } ||
            samples.map { it.phases.decodeEvals }.distinct().size != 1 ||
            samples.map { it.digest }.distinct().size != 1) return false
        val base = samples.filter { !it.mode.experimental }.map { it.phases.decodeRate ?: return false }
        val test = samples.filter { it.mode.experimental }.map { it.phases.decodeRate ?: return false }
        // Both candidate runs must beat even the faster baseline by a measurable margin.
        return test.min() >= base.max() * 1.10
    }

    private fun average(v: List<Double>) = v.takeIf { it.size == 2 }?.average()
    internal fun fmt(v: Double?) = v?.let { String.format(Locale.forLanguageTag("pl-PL"), "%.1f", it) } ?: "—"

    data class Sample(val mode: GgufBenchMode, val phases: GgufPhaseStats, val ttftMs: Long?, val digest: String)
}
