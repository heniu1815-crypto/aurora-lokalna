package dev.nanochat

/** Literal rows are never sent through a generative model. */
internal sealed interface DocumentTableRequest {
    val delimiter: Char
    data class Literal(val csv: String, override val delimiter: Char) : DocumentTableRequest
    data class Draft(override val delimiter: Char) : DocumentTableRequest
    data class Missing(val reason: String, override val delimiter: Char) : DocumentTableRequest

    companion object {
        private val column = Regex("""[\p{L}\p{N}_-]+(?:[ ]+[\p{L}\p{N}_-]+){0,3}""")
        private val namedColumns = portableWordRegex("""\b(?:kolumn(?:y|ami)|nagł[oó]wk(?:i|ami))\s*[:=]?\s*(.+?)(?=\s+i\s+(?:(?:\d{1,4}|jeden|dwa|trzy|cztery)\s+)?(?:rekord|wiersz)|[.\n]|$)""")
        private val namedRows = portableWordRegex("""\b(?:rekord(?:y|ami|ów)?|wiersz(?:e|ami|y)?)(?:\s*[:=]\s*|\s+)""")
        private val namedRowCount = portableWordRegex("""\b(\d{1,4}|jeden|dwa|trzy|cztery)\s+(?:rekord(?:y|ami|ów)?|wiersz(?:e|ami|y)?)\b""")
        private val endRows = portableWordRegex("""[.;]\s+(?:użyj|uzyj|zastosuj|nie|jeżeli|jeśli|kodowanie|oddziel|rozdziel|bez|niczego|separator)\b""")
        private val comma = portableWordRegex("""(?:\b(?:użyj|uzyj|oddziel\p{L}*|rozdziel\p{L}*|separator)\b[^.\n]{0,40}\bprzecink\p{L}*|\bpo\s+przecinku\b)""")
        private val semicolon = portableWordRegex("""(?:\b(?:użyj|uzyj|oddziel\p{L}*|rozdziel\p{L}*|separator)\b[^.\n]{0,40}\bśrednik\p{L}*|\bpo\s+średniku\b)""")
        private val headersOnly = portableWordRegex("""\b(?:nie\s+(?:dodawaj|dopisuj|dodaj)\s+(?:żadnych\s+)?(?:danych|wierszy|rekordów)|bez\s+danych|tylko\s+nagłówki|same\s+nagłówki)\b""")
        private val allowsExamples = portableWordRegex("""\b(?:przykładow\p{L}*|fikcyjn\p{L}*|syntetyczn\p{L}*|wymyśl\p{L}*)\b""")
        private val noExamples = portableWordRegex("""\b(?:nie\s+(?:dopisuj|dodawaj|wymyślaj)|bez)\s+(?:przykładow\p{L}*|fikcyjn\p{L}*|syntetyczn\p{L}*|przykład\p{L}*|danych)\b""")
        private val proseNoun = portableWordRegex("""\b(?:utwórz|utworz|zrób|zrob|napisz|pokaż|pokaz|zapisz|wyeksportuj|przygotuj|tabelę|tabele|kolumn(?:y|ami)|nagł[oó]wk(?:i|ami)|rekord(?:y|ami|ów)?|wiersz(?:e|ami|y)?)\b""")
        private val conjunct = Regex("""(?iu)\s+(?:i|oraz)\s+""")

        fun plan(brief: String): DocumentTableRequest {
            val text = brief.trim().removePrefix("\uFEFF")
            val wantsComma = comma.containsMatchIn(text)
            val wantsSemicolon = semicolon.containsMatchIn(text)
            if (wantsComma && wantsSemicolon) {
                return Missing("Wskaż jeden separator kolumn: przecinek albo średnik.", ';')
            }
            val preferred = if (wantsComma) ',' else ';'
            val first = text.lineSequence().firstOrNull().orEmpty()
            val direct = if (!proseNoun.containsMatchIn(first) || first.startsWith('"'))
                runCatching { OfficeFiles.rows(text, input = OfficeTableInput.CSV) }.getOrNull()
            else null
            if (direct != null && isHeader(direct.first())) {
                val sep = if (wantsComma || wantsSemicolon) preferred else OfficeFiles.detectedCsvDelimiter(first)
                return literal(direct, sep)
            }

            val headerMatch = namedColumns.find(text)
            if (headerMatch != null) {
                val headerText = headerMatch.groupValues[1].trim().trimEnd(';', ':')
                val header = parseRow(headerText)?.map(String::trim)
                if (header == null || !isHeader(header)) {
                    return Missing("Nie udało się rozpoznać nazw kolumn. Podaj je w jednym wierszu, oddzielone przecinkami albo średnikami.", preferred)
                }
                val remaining = text.substring(headerMatch.range.last + 1)
                val rowMatch = namedRows.find(remaining)
                val wantsEmpty = headersOnly.containsMatchIn(remaining)
                if (wantsEmpty && rowMatch != null) {
                    return Missing("Polecenie jednocześnie podaje rekordy i prosi o pustą tabelę. Wskaż jedną wersję.", preferred)
                }
                if (wantsEmpty &&
                    !allowsExamples.containsMatchIn(text) &&
                    !remaining.contains(portableWordRegex("""\b(?:wykorzystaj|oblicz|wypełnij|na podstawie|z pliku|z załącznika)\b"""))) {
                    val sep = if (wantsComma || wantsSemicolon) preferred else OfficeFiles.detectedCsvDelimiter(headerText)
                    return literal(listOf(header), sep)
                }
                val requestedCount = namedRowCount.find(remaining)?.groupValues?.get(1)?.lowercase()?.let {
                    it.toIntOrNull() ?: mapOf("jeden" to 1, "dwa" to 2, "trzy" to 3, "cztery" to 4)[it]
                }
                if (rowMatch != null) {
                    val tail = remaining.substring(rowMatch.range.last + 1)
                    val data = tail.substring(0, endRows.find(tail)?.range?.first ?: tail.length).trim().trimEnd('.')
                    val parsed = exactRows(header, data)
                    return if (parsed != null && (requestedCount == null || parsed.size == requestedCount)) {
                        literal(listOf(header) + parsed, preferred)
                    } else if (allowsExamples.containsMatchIn(text) && !noExamples.containsMatchIn(text)) {
                        Draft(preferred)
                    } else Missing("Nie udało się jednoznacznie odczytać rekordów. Podaj po jednym pełnym rekordzie w każdym wierszu.", preferred)
                }
                if (requestedCount == null && !allowsExamples.containsMatchIn(text) &&
                    !remaining.contains(portableWordRegex("""\b(?:wykorzystaj|oblicz|wypełnij|na podstawie|z pliku|z załącznika|z zalacznika|danymi|dane|wartości)\b"""))) {
                    return literal(listOf(header), preferred)
                }
            }
            if (allowsExamples.containsMatchIn(text) && !noExamples.containsMatchIn(text)) return Draft(preferred)
            return Missing("Podaj nagłówek i dane tabeli (po jednym rekordzie na linię) albo poproś wprost o dane przykładowe. Nie dopiszę niepodanych rekordów.", preferred)
        }

        private fun parseRow(raw: String): List<String>? = runCatching {
            OfficeFiles.rows(raw, input = OfficeTableInput.CSV).single()
        }.getOrNull()

        private fun isHeader(row: List<String>): Boolean = row.size >= 2 &&
            row.all { column.matches(it.trim()) } && row.map { it.trim().lowercase() }.distinct().size == row.size

        private fun exactRows(header: List<String>, data: String): List<List<String>>? {
            if (data.isBlank()) return null
            val separator = runCatching { OfficeFiles.detectedCsvDelimiter(data) }.getOrNull() ?: return null
            val literal = OfficeFiles.csvRecord(header, separator) + "\n" + data
            val rows = runCatching { OfficeFiles.rows(literal, input = OfficeTableInput.CSV).drop(1) }.getOrNull()
            // In one-line prose, blanks around separators are punctuation, not data.
            // Actual CSV and quoted/multiline rows retain literal cells.
            val naturalInline = '"' !in data && '\n' !in data && '\r' !in data
            if (!rows.isNullOrEmpty()) return if (naturalInline) rows.map { row -> row.map(String::trim) } else rows
            if (!naturalInline) return null
            val parts = data.split(conjunct)
            if (parts.size < 2) return null
            return parts.map {
                parseRow(it.trim())?.takeIf { row -> row.size == header.size }?.map(String::trim) ?: return null
            }
        }

        private fun literal(rows: List<List<String>>, delimiter: Char): Literal =
            Literal(rows.joinToString("\n") { OfficeFiles.csvRecord(it) }, delimiter)
    }
}
