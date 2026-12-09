package dev.nanochat

import java.text.Normalizer
import java.util.Locale

/** Explicit text/data contracts only. Unknown syntax is left to ordinary chat. */
internal object VerifiedContracts {
    private const val CI = "(?iu)"
    private const val FLAGS = "(?isu)"
    private const val NAME = """[\p{L}\p{N}][\p{L}\p{N} _-]{0,55}"""
    private const val KEY = """[\p{L}][\p{L}\p{N}_-]{0,23}"""
    private const val ID = """[\p{L}\p{N}][\p{L}\p{N}_-]{0,24}"""
    private val source = Regex("""(?:^|\s)\[([A-Z][A-Z0-9_-]{0,7})]\s+""")
    private val quoteRule = Regex(FLAGS + """^(.+?)\s+Użyj tylko ($ID)\.\s+Zwróć dokładny cytat tego jednego zdania po prefiksie ($ID): i jednej spacji\.\s+Nie dodawaj cudzysłowu\.?$""")
    private val missingClock = Regex(FLAGS + """^(.+?)\s+Podaj godzinę ($KEY) w formacie GG:MM\.\s+Jeśli żadna notatka jej nie podaje,\s*odpowiedz wyłącznie ([\p{L}][\p{L}_-]{0,29})\.\s+Nie przewiduj godziny\.?$""")
    private val clockHint = portableWordRegex("""\d|\bgodz\p{L}*|\bczas\p{L}*|\b(?:o|od|do|około|przed|po|między|rano|wieczorem|wczesnym|późnym|nocą|kwadrans|minut\p{L}*|wpół|południ\p{L}*|północ\p{L}*|pół|świt\p{L}*|zmierzch\p{L}*)\b""")
    private val sentence = Regex("""^[^.!?\n\[\]<>]+[.!?]$""")
    private val dateOnly = Regex(CI + """^(?:(?:termin|data|dzień) $KEY (?:to|przypada na) (?:poniedziałek|wtorek|środę|czwartek|piątek|sobotę|niedzielę)|$NAME (?:złożył(?:a)?|podpisał(?:a)?|odebrał(?:a)?|wysłał(?:a)?) $NAME w (?:poniedziałek|wtorek|środę|czwartek|piątek|sobotę|niedzielę))[.]$""")
    private val grouping = Regex(FLAGS + """^(?:Dane|Rekordy)\s*\(($KEY),\s*($KEY)\):\s*(.+?)\.\s+Zwróć (?:wyłącznie|tylko) obiekt JSON,\s*klucze to pełne nazwy ($KEY),\s*wartości to sumy ($KEY) jako liczby całkowite\.?$""")
    private val groupRow = Regex("""($NAME),\s*(-?\d{1,12})""")
    private val record = Regex(FLAGS + """^Odczytaj:\s*(.+?)\.\s+Zwróć (?:tylko|wyłącznie) obiekt JSON z dokładnie (?:trzema|czterema|[2-6]) kluczami:\s*(.+?)[.]?$""")
    private val field = Regex(CI + """^($KEY)\s*\((tekst z zerami|liczba całkowita|null przy braku obserwacji)\)$""")
    private val cell = Regex(CI + """^($KEY)\s*:?[ \t]+([0-9]{1,24}|-\d{1,12})$""")
    private val missingCell = Regex(CI + """^(?:nie odnotowano|nie podano|nie zmierzono) ($KEY)$""")
    private val csv = Regex(FLAGS + """^(?:Podaj|Zwróć) (?:tylko|wyłącznie) nagłówek CSV z kolumnami (.+?)\.\s+Rozdziel je (przecinkami|średnikami) bez spacji, nie używaj cudzysłowu\.\s+Nie twórz pliku(?: ani innych wierszy)?\.?$""")
    private val statuses = Regex(FLAGS + """^Dane:\s*(.+?)\.\s+Zwróć (?:dokładnie|tylko|wyłącznie) kody pozycji ([\p{L}\p{N} _-]{1,40}?) w podanej kolejności, rozdzielone (pojedynczą spacją|przecinkami bez spacji|średnikami bez spacji)\.\s+Bez wstępu\.?$""")
    private val statusRow = Regex(CI + """^($ID) ma (?:stan )?([\p{L}\p{N} _-]{1,40})$""")
    private val literalLines = Regex(FLAGS + """^Odpowiedz dokładnie w (dwóch|trzech|czterech|[2-4]) liniach, bez listy i Markdown\.\s+W pierwszej wpisz:\s+(.+)$""")
    private val literalMarker = Regex(CI + """(?:^|\s)W (drugiej|trzeciej|czwartej) wpisz:\s+""")

    fun answer(input: String): String? {
        if (input.length !in 24..5500) return null
        return cite(input) ?: group(input) ?: extract(input) ?: format(input)
    }

    private fun notes(text: String): Map<String, String>? {
        val tags = source.findAll(text).toList()
        if (tags.size !in 2..12 || tags.first().range.first != 0) return null
        val out = linkedMapOf<String, String>()
        for ((i, tag) in tags.withIndex()) {
            val label = tag.groupValues[1]
            val body = text.substring(tag.range.last + 1, tags.getOrNull(i + 1)?.range?.first ?: text.length).trim()
            if (body.length !in 2..500 || '[' in body || ']' in body || out.put(label, body) != null) return null
        }
        return out
    }

    private fun cite(input: String): String? {
        quoteRule.matchEntire(input)?.destructured?.let { (body, label, prefix) ->
            if (label != prefix) return null
            val exact = notes(body)?.get(label) ?: return null
            if (!sentence.matches(exact)) return null
            return "$label: $exact"
        }
        val (body, _, absent) = missingClock.matchEntire(input)?.destructured ?: return null
        val entries = notes(body) ?: return null
        // We can prove absence for the bounded date-only grammar, not arbitrary prose or vague time.
        if (entries.values.any { clockHint.containsMatchIn(it) || !dateOnly.matches(it) }) return null
        return absent
    }

    private fun key(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
            .replace(Regex("""\p{M}"""), "")

    private fun group(input: String): String? {
        val (groupName, metric, body, labelPlural, sumMetric) = grouping.matchEntire(input)?.destructured ?: return null
        val stem = key(groupName).trimEnd('a', 'e', 'o', 'y', 'i')
        val rawMetric = key(metric)
        val renderedMetric = key(sumMetric)
        val matchingMetric = renderedMetric == rawMetric ||
            (rawMetric.length >= 5 && rawMetric.endsWith('i') && renderedMetric == rawMetric.dropLast(1))
        if (stem.length < 2 || !key(labelPlural).startsWith(stem) || !matchingMetric) return null
        val rows = groupRow.findAll(body).toList().takeIf { it.size in 1..120 } ?: return null
        val sums = linkedMapOf<String, Long>()
        var end = 0
        for ((i, row) in rows.withIndex()) {
            val gap = body.substring(end, row.range.first).trim()
            if (i == 0 && gap.isNotEmpty() || i > 0 && gap !in setOf(",", ";")) return null
            val (label, raw) = row.destructured
            val clean = label.trimEnd()
            sums[clean] = (sums[clean] ?: 0L) + (raw.toLongOrNull() ?: return null)
            end = row.range.last + 1
        }
        if (body.substring(end).isNotBlank()) return null
        return StrictJson.printed(JsonValue.Obj(sums.mapValues { JsonValue.Scalar(it.value.toString()) }))
    }

    private fun extract(input: String): String? {
        val m = record.matchEntire(input) ?: return null
        val body = m.groupValues[1]
        val fields = m.groupValues[2].split(',').map(String::trim)
        val count = Regex("""(?:dokładnie) (trzema|czterema|[2-6]) kluczami""", RegexOption.IGNORE_CASE)
            .find(input)?.groupValues?.get(1) ?: return null
        if (fields.size != (when (count.lowercase(Locale.ROOT)) { "trzema" -> 3; "czterema" -> 4; else -> count.toIntOrNull() })) return null
        val specs = fields.map { field.matchEntire(it) ?: return null }
        val allowed = specs.map { key(it.groupValues[1]) }.toSet()
        if (allowed.size != specs.size) return null
        val supplied = linkedMapOf<String, String?>()
        for (item in body.split(';')) {
            val p = item.trim()
            val value = cell.matchEntire(p)
            val unavailable = missingCell.matchEntire(p)
            val surface = key(value?.groupValues?.get(1) ?: unavailable?.groupValues?.get(1) ?: return null)
            val name = if (surface in allowed) surface else {
                if (unavailable == null) return null
                val candidates = allowed.filter { label ->
                    surface == label + "u" || surface == label + "a" ||
                        (label.endsWith('a') && surface in setOf(label.dropLast(1) + "y", label.dropLast(1) + "i"))
                }
                candidates.singleOrNull() ?: return null
            }
            if (name in supplied) return null
            supplied[name] = value?.groupValues?.get(2)
        }
        if (supplied.size != fields.size) return null
        val result = linkedMapOf<String, JsonValue>()
        val used = hashSetOf<String>()
        for (spec in specs) {
            val (label, type) = spec.destructured
            val id = key(label)
            if (id !in supplied || !used.add(id)) return null
            val raw = supplied[id]
            result[label] = when (type.lowercase(Locale.ROOT)) {
                "tekst z zerami" -> JsonValue.Str(raw?.takeIf { it.all(Char::isDigit) } ?: return null)
                "liczba całkowita" -> JsonValue.Scalar(raw?.toLongOrNull()?.toString() ?: return null)
                else -> JsonValue.Scalar(if (raw == null) "null" else raw.toLongOrNull()?.toString() ?: return null)
            }
        }
        return StrictJson.printed(JsonValue.Obj(result))
    }

    private fun format(input: String): String? {
        csv.matchEntire(input)?.destructured?.let { (body, delimiter) ->
            val names = body.split(',').map(String::trim)
            if (names.size !in 1..36 || names.toSet().size != names.size || names.any { !Regex(NAME).matches(it) }) return null
            // Do not generate formulas even if this raw header is later pasted into a sheet.
            return names.joinToString(if (delimiter.equals("średnikami", true)) ";" else ",")
        }
        statuses.matchEntire(input)?.destructured?.let { (body, sought, separator) ->
            val parts = body.split(';')
            if (parts.size !in 1..120) return null
            val codes = hashSetOf<String>()
            val keep = arrayListOf<String>()
            for (part in parts) {
                val (code, state) = statusRow.matchEntire(part.trim())?.destructured ?: return null
                if (!codes.add(code)) return null
                if (state.equals(sought, true)) keep += code
            }
            return keep.takeIf(List<String>::isNotEmpty)?.joinToString(when (separator.lowercase(Locale.ROOT)) {
                "przecinkami bez spacji" -> ","
                "średnikami bez spacji" -> ";"
                else -> " "
            })
        }
        val (size, body) = literalLines.matchEntire(input)?.destructured ?: return null
        val expected = when (size.lowercase(Locale.ROOT)) { "dwóch" -> 2; "trzech" -> 3; "czterech" -> 4; else -> size.toInt() }
        val markers = literalMarker.findAll(body).toList()
        if (markers.map { it.groupValues[1].lowercase(Locale.ROOT) } != listOf("drugiej", "trzeciej", "czwartej").take(expected - 1)) return null
        val parts = literalMarker.split(body).map(String::trim)
        if (parts.size != expected || parts.any { !sentence.matches(it) || it.length > 200 }) return null
        return parts.joinToString("\n")
    }
}
