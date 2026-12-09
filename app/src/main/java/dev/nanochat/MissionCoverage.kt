package dev.nanochat

import java.security.MessageDigest

/** App-owned coverage and exact local attachments. Only model excerpts may be sampled. */
internal object MissionCoverage {
    data class Source(val step: Int, val title: String, val origin: String, val text: String?,
                      val partial: Boolean = false, val artifact: String? = null)
    data class WebStep(val step: Int, val pages: Int, val quotes: Int, val scope: String, val partial: Boolean)
    data class ModelInput(val source: Source, val excerpt: String) {
        val omitted: Boolean get() = excerpt.length < source.text.orEmpty().length
    }
    data class Report(val body: String, val partial: Boolean, val detached: Int)

    fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    fun verifiedBody(expected: String, actual: String): String {
        check(expected.length == 64 && digest(actual) == expected) {
            "Pełny zapis kroku zmienił się. Nie użyto niezgodnego pliku; uruchom analizę ponownie."
        }
        return actual
    }

    data class Diff(val text: String, val removed: Int, val added: Int)

    /** Whole LCS diff of two independently passed files. Preserves differences in line endings. */
    fun diff(left: String, right: String): Diff {
        fun records(text: String): List<String> {
            val out = ArrayList<String>()
            var start = 0
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                if (c == '\r' && text.getOrNull(i) == '\n') i++
                if (c == '\r' || c == '\n') { out += text.substring(start, i); start = i }
            }
            if (start < text.length) out += text.substring(start)
            return out
        }
        val a = records(left)
        val b = records(right)
        require(left.length + right.length <= 59_000 && a.size <= 250 && b.size <= 250) {
            "Porównaj dwa pliki tekstowe do 250 wierszy każdy i 59 tys. znaków łącznie."
        }
        if (a == b) return Diff("Teksty są identyczne.", 0, 0)
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            dp[i][j] = if (a[i] == b[j]) dp[i+1][j+1] + 1 else maxOf(dp[i+1][j],dp[i][j+1])
        fun visible(text: String) = text.replace("\r\n", "␍␊").replace("\r", "␍").replace("\n", "␊")
        var i = 0; var j = 0; var removed = 0; var added = 0
        val changes = buildString {
            while (i < a.size || j < b.size) {
                if (i < a.size && j < b.size && a[i] == b[j]) { i++; j++ }
                else if (i < a.size && (j == b.size || dp[i+1][j] >= dp[i][j+1])) {
                    appendLine("Usunięto (-), linia ${i+1}: " + visible(a[i++]))
                    removed++
                } else {
                    appendLine("Dodano (+), linia ${j+1}: " + visible(b[j++]))
                    added++
                }
            }
        }
        return Diff(changes.trimEnd('\n'),removed,added)
    }

    fun modelInputs(sources: List<Source>, totalChars: Int = 3_900): List<ModelInput> {
        val available = sources.filter { !it.text.isNullOrBlank() }
        val allowance = (totalChars / maxOf(1, available.size)).coerceAtLeast(0)
        return available.map { ModelInput(it, it.text!!.take(allowance).dropLastWhile(Char::isHighSurrogate)) }
    }

    fun coverage(web: List<WebStep>, local: List<Source>): List<String> = buildList {
        for (step in web) add("Krok ${step.step} (internet): ${step.pages} stron, ${step.quotes} cytatów. ${line(step.scope)}".trim())
        for (source in local) {
            val label = when {
                source.text == null -> "bez zapisanego wyniku"
                source.partial -> "wynik częściowy"
                else -> "wynik dostępny"
            }
            add("Krok ${source.step}: $label. Źródło lokalne: ${line(source.origin)}.")
        }
    }

    fun markdown(
        webReport: String?, web: List<WebStep>, local: List<Source>, modelDraft: String?,
        interpretationScope: String?, maxBytes: Int, detach: (Source) -> String,
    ): Report {
        val chunks = mutableListOf<String>()
        val coverage = coverage(web, local)
        chunks += "# Raport z zadania\n\n## Zakres danych\n" +
            coverage.joinToString("\n") { "- $it" }.ifBlank { "Nie przekazano wyników narzędzi." }
        if (!webReport.isNullOrBlank()) chunks += webReport
        var detached = 0
        val mandatory = local.map { source ->
            "## Krok ${source.step} · ${line(source.title)}\nDane lokalne · ${line(source.origin)}\n" +
                (source.text?.let { "SHA-256 tekstu UTF-8: ${digest(it)}" } ?: "Nie zapisano wyniku tego kroku.")
        }
        // Reserve room for a reference to every result. An oversized section becomes an attachment.
        val reserve = bytes(chunks.joinToString("\n\n") + mandatory.joinToString("\n\n")) + (local.size + 1) * 520
        var remaining = (maxBytes - reserve).coerceAtLeast(0)
        local.forEachIndexed { index, source ->
            val literal = source.text?.let(::literalBlock)
            var appendix = mandatory[index]
            if (literal != null) {
                val size = bytes(literal)
                appendix += if (size <= remaining) {
                    remaining -= size
                    "\n\n" + literal
                } else {
                    detached++
                    "\nPełny zapis wyniku jest w pliku: ${line(source.artifact ?: detach(source))}."
                }
            }
            chunks += appendix
        }
        if (!modelDraft.isNullOrBlank()) {
            val draft = "## Opracowanie modelu (interpretacja)\n\n" +
                (interpretationScope?.let { "$it\n\n" } ?: "") + modelDraft
            if (bytes(draft) <= remaining) chunks.add(if (webReport.isNullOrBlank()) 1 else 2, draft)
            else {
                chunks += "Opracowanie modelu nie zmieściło się razem z materiałem źródłowym; zachowano dane lokalne."
                detached++
            }
        } else if (!interpretationScope.isNullOrBlank()) chunks += interpretationScope
        val body = chunks.joinToString("\n\n").trimEnd()
        require(bytes(body) <= maxBytes) { "Raport przekracza limit zapisu. Rozdziel analizę na mniejsze zadania." }
        return Report(body, partial = web.any { it.partial } || local.any { it.partial || it.text == null } || detached > 0, detached)
    }

    /** The quote and local-result rows share a fixed six-column schema, never an inferred join. */
    fun table(webCsvRows: List<List<String>>, web: List<WebStep>, local: List<Source>,
              maxBytes: Int, detach: (Source) -> String): Report {
        val defaultHeader = listOf("Rodzaj", "ID cytatu", "Fragment", "Tytuł źródła", "Adres źródła", "Zakres")
        require(webCsvRows.all { it.size == defaultHeader.size })
        val rows = mutableListOf(webCsvRows.firstOrNull() ?: defaultHeader)
        rows += webCsvRows.drop(1)
        rows += coverage(web, local).map { listOf("Zakres", "", it, "", "", "") }
        var remaining = (maxBytes - bytes(csv(rows)) - (local.size + 1) * 640).coerceAtLeast(0)
        var detached = 0
        for (source in local) {
            val title = "Krok ${source.step} · ${line(source.title)}"
            val detail = line(source.origin) + if (source.partial) " · wynik częściowy" else ""
            val full = source.text
            if (full == null) {
                rows += listOf("Wynik lokalny", "", "Nie zapisano wyniku.", title, "", detail)
                continue
            }
            val slices = split(full, 2_500)
            val block = slices.mapIndexed { i, part ->
                listOf("Wynik lokalny", "", part, title, "", "$detail · fragment ${i+1}/${slices.size}")
            }
            val cost = bytes(csv(block)) + 1
            if (cost <= remaining) {
                rows += block
                remaining -= cost
            } else {
                detached++
                val name = source.artifact ?: detach(source)
                rows += listOf("Załącznik lokalny", "", "Pełny zapis: $name. SHA-256: ${digest(full)}", title, "", detail)
            }
        }
        val body = csv(rows)
        require(bytes(body) <= maxBytes) { "Arkusz przekracza limit zapisu. Rozdziel źródła na osobne zadania." }
        return Report(body, partial = web.any { it.partial } || local.any { it.partial || it.text == null } || detached > 0, detached)
    }

    private fun csv(rows: List<List<String>>) = rows.joinToString("\n") { row ->
        row.joinToString(";") { value -> "\"${value.replace("\"", "\"\"")}\"" }
    }
    private fun bytes(s: String) = s.encodeToByteArray().size
    private fun line(text: String) = text.lineSequence().joinToString(" ").take(300)
    private fun split(text: String, chars: Int): List<String> {
        if (text.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            var end = (i + chars).coerceAtMost(text.length)
            if (end < text.length && text[end-1].isHighSurrogate()) end--
            out += text.substring(i,end)
            i = end
        }
        return out
    }

    private fun literalBlock(text: String): String = buildString {
        // Indentation protects removed-line markers and prevents supplied lines closing the fence.
        appendLine("```text")
        text.lineSequence().forEach { appendLine("    $it") }
        append("```")
    }
}
