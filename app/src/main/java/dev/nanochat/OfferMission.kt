package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale

internal data class OfferSource(val name: String, val excerpts: List<OfferExcerpt>, val gaps: List<String>)
internal data class OfferExcerpt(val location: String, val text: String)

internal object OfferMission {
    const val MIN = 2
    const val MAX = 5
    private val filename = Regex("""[^/\\:\p{Cntrl}\p{Cf}]{1,93}\.(?i:md|txt|csv|pdf)""")
    fun accepts(name: String): Boolean = name == name.trim() && filename.matches(name)
    fun files(args: String): List<String> = args.lines().also {
        require(it.size in MIN..MAX && it.distinct().size == it.size && it.all(::accepts)) {
            "Wybierz od 2 do 5 różnych plików TXT, Markdown, CSV lub PDF z projektu."
        }
    }
    const val REPORT_INPUT = "porownanie-ofert-v1"
    fun plan(names: List<String>, active: Boolean): Mission {
        val selected = files(names.joinToString("\n"))
        require(selected == names)
        return MissionPlan.new("Porównaj oferty i zapisz PDF: " + selected.joinToString("; "), listOf(
            MissionStep(MissionAction.OFFER_SCAN, "Odczytaj wskazane oferty", names.joinToString("\n")),
            MissionStep(MissionAction.OFFER_REPORT, "Porównaj ustalenia i sprawdź cytaty", REPORT_INPUT),
            MissionStep(MissionAction.EXPORT, "Zapisz i sprawdź PDF", "pdf"),
        ), active)
    }

    /** Deliberately strict composer path. No guessing paths, scopes or requests with extra actions. */
    fun command(text: String): Mission? {
        val prefix = Regex("""(?iu)^porównaj oferty\s*:\s*""")
        val m = prefix.find(text) ?: return null
        val args = text.substring(m.range.last + 1).replace(Regex("""(?iu)\s+i\s+(?:zapisz|zrób)\s+(?:raport\s+)?(?:w\s+|do\s+)?pdf[.!]?\s*$"""), "")
        val names = args.split(';', '\n').map { it.trim().removeSurrounding("\"") }
        return plan(names, true)
    }

    fun isPilot(m: Mission) = m.steps.any { it.action == MissionAction.OFFER_SCAN || it.action == MissionAction.OFFER_REPORT }
    fun hasShape(m: Mission) = m.steps.map { it.action } == listOf(MissionAction.OFFER_SCAN, MissionAction.OFFER_REPORT, MissionAction.EXPORT) &&
        m.steps[1].input == REPORT_INPUT && m.steps[2].input == "pdf"
    private const val MAX_SNAPSHOT = 120_000
    private fun visible(raw: String): String = Normalizer.normalize(raw, Normalizer.Form.NFC)
        .map { if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("").trim()

    fun encode(sources: List<OfferSource>): String {
        require(sources.size in MIN..MAX && sources.map { it.name }.distinct().size == sources.size)
        return JSONArray(sources.map { source ->
            require(accepts(source.name) && source.excerpts.size <= 250)
            val excerpts = source.excerpts.map { OfferExcerpt(visible(it.location).take(100), visible(it.text).take(600).dropLastWhile(Char::isHighSurrogate)) }
            require(excerpts.all { it.location.isNotBlank() })
            val gaps = source.gaps.map { visible(it).take(260) }.filter(String::isNotBlank).toMutableList()
            if (source.excerpts.any { visible(it.text).length > 600 }) gaps += "Skrócono fragmenty przekraczające 600 znaków."
            JSONObject().put("name", source.name).put("gaps", JSONArray(gaps.distinct().take(24)))
                .put("excerpts", JSONArray(excerpts.filter { it.text.isNotBlank() }.map { JSONObject().put("ref", it.location).put("text", it.text) }))
        }).toString().also { require(it.encodeToByteArray().size <= MAX_SNAPSHOT) { "Oferty przekraczają limit odczytu. Wybierz krótsze dokumenty." } }
    }

    fun decode(raw: String, expected: List<String>): List<OfferSource> {
        require(raw.encodeToByteArray().size <= MAX_SNAPSHOT)
        val a = JSONArray(raw)
        require(a.length() == expected.size && expected.size in MIN..MAX)
        return List(a.length()) { i ->
            val x = a.getJSONObject(i)
            val name = x.getString("name")
            val gaps = x.getJSONArray("gaps")
            val text = x.getJSONArray("excerpts")
            require(name == expected[i] && accepts(name) && gaps.length() <= 24 && text.length() <= 250)
            OfferSource(name, List(text.length()) { j -> text.getJSONObject(j).let {
                OfferExcerpt(it.getString("ref"), it.getString("text"))
            }.also { require(it.location.length in 1..100 && it.text.length in 1..600 && it.location == visible(it.location) && it.text == visible(it.text)) } },
                List(gaps.length()) { j -> gaps.getString(j).also { require(it.length in 1..260 && it == visible(it)) } })
        }
    }

    private enum class Field(val label: String, vararg val keys: String) {
        PRICE("Cena", "cena", "cena netto", "cena brutto", "cena całkowita", "cena całkowita netto", "cena całkowita brutto", "wartość netto", "wartość brutto", "suma netto", "suma brutto", "kwota", "kwota netto", "kwota brutto"),
        DELIVERY("Dostawa", "dostawa", "termin dostawy", "termin realizacji", "czas dostawy", "czas realizacji"),
        WARRANTY("Gwarancja", "gwarancja", "okres gwarancji"),
        PAYMENT("Płatność", "płatność", "termin płatności", "warunki płatności"),
        VALIDITY("Ważność", "ważność", "ważność oferty", "oferta ważna do"),
    }
    private data class Money(val amount: BigDecimal, val currency: String, val basis: String)
    private data class Fact(val key: String, val value: String, val excerpt: OfferExcerpt, val money: Money?)
    internal data class Report(val body: String, val partial: Boolean, val facts: Int)
    private val fields = Field.entries.flatMap { field -> field.keys.map { it to field } }.toMap()
    private val labelled = Regex("""^\s*(?:[-*•]\s+|#{1,6}\s+)?\*{0,2}([^:]{1,60})\s*:\s*\*{0,2}\s*(.+?)\s*$""")
    // Only literal quotation, never an instruction or fact inferred from a label.
    private val ancillaryLabels = setOf(
        "dysk", "dyski", "dysk w zestawie", "dyski w zestawie", "nośnik", "pamięć masowa",
        "wyposażenie", "zawartość zestawu", "w zestawie", "kompletacja", "akcesoria",
        "wysyłka", "koszt wysyłki", "koszt dostawy", "forma dostawy", "warunki dostawy",
        "zakres dostawy", "sposób dostawy", "odbiór", "odbiór osobisty", "miejsce odbioru",
        "warunki odbioru", "wyłączenia", "ograniczenia", "nie obejmuje", "poza ceną"
    )
    private val ancillaryPrefix = Regex("""(?iu)^(?:[-*•]\s+)?(?:bez dysk[óu]w?\b|bez nośnik[óu]w?\b|dyski?\s+(?:[0-9]+|w zestawie\b|nie (?:są|wchodzą)\b|w komplecie\b)|odbiór (?:osobisty|wyłącznie|tylko)\b|tylko odbiór\b|brak (?:wysyłki|dostawy|dysku|dysków)\b|bez wysyłki\b|wysyłka (?:dodatkowo|płatna|niemożliwa)\b)""")
    private fun label(match: MatchResult?) = match?.groupValues?.get(1)?.trim()?.trim('*')?.trim()?.lowercase(Locale.ROOT)

    private fun ancillaryDifferences(sources: List<OfferSource>): Pair<String, Boolean> {
        val notes = sources.map { s -> s.excerpts.filter { q ->
            val key = label(labelled.matchEntire(q.text))
            key !in fields && (key in ancillaryLabels || ancillaryPrefix.containsMatchIn(q.text))
        }.distinctBy(OfferExcerpt::text) }
        if (notes.all { it.isEmpty() }) return "" to false
        val common = notes.map { rows -> rows.map(OfferExcerpt::text).toSet() }.reduce { a, b -> a.intersect(b) }
        var clipped = false
        val text = buildString {
            appendLine("Dodatkowe warunki, które odnotowano dosłownie (bez interpretacji)")
            if (common.isNotEmpty()) {
                common.take(4).forEach { value ->
                    val refs = notes.mapIndexed { i, rows -> "[${i + 1}, ${rows.first { it.text == value }.location}]" }.joinToString(" ")
                    appendLine("  Wspólny zapis $refs $value")
                }
                if (common.size > 4) {
                    appendLine("  Liczba pominiętych wspólnych zapisów dodatkowych: ${common.size - 4}.")
                    clipped = true
                }
            }
            notes.forEachIndexed { index, rows ->
                val differing = rows.filterNot { it.text in common }
                differing.take(6).forEach { q -> appendLine("  [${index + 1}, ${q.location}] ${q.text}") }
                if (differing.size > 6) {
                    appendLine("  [${index + 1}] Liczba pominiętych zapisów dodatkowych: ${differing.size - 6}.")
                    clipped = true
                }
                if (rows.isEmpty()) appendLine("  [${index + 1}] Nie odnaleziono rozpoznawalnych zapisów dodatkowych; to nie potwierdza ich braku w ofercie.")
            }
            appendLine("  Nie wyliczono ceny z wysyłką ani nie oceniono, co należy się kupującemu.")
        }
        // A missing counterpart or clipped quotation does not support a full ancillary comparison.
        return text.trimEnd() to (clipped || notes.any { it.isEmpty() })
    }

    private val currency = """PLN|EUR|USD|GBP|zł|€|\$|£"""
    private val price = Regex("""(?iu)^(?:($currency)\s*)?((?:[0-9]+|[0-9]{1,3}(?:[\u00a0\u202f .][0-9]{3})+)(?:[,.][0-9]{1,2})?)\s*(?:($currency)\s*)?(netto|brutto)?$""")
    private fun currencyCode(raw: String) = when (raw.lowercase(Locale.ROOT)) {
        "zł" -> "PLN"; "€" -> "EUR"; "$" -> "USD"; "£" -> "GBP"; else -> raw.uppercase(Locale.ROOT)
    }
    private fun money(field: String, value: String): Money? {
        val match = price.matchEntire(value) ?: return null
        val (_, leading, literal, trailing, tax) = match.groupValues
        if (leading.isNotEmpty() == trailing.isNotEmpty()) return null
        val basis = listOf(field.substringAfterLast(' ').takeIf { it == "netto" || it == "brutto" }, tax.lowercase(Locale.ROOT).ifEmpty { null }).filterNotNull().distinct()
        if (basis.size != 1) return null
        val decimalPart = literal.lastIndexOfAny(charArrayOf('.', ','))
            .takeIf { it >= 0 && literal.length - it - 1 in 1..2 }
        val grouped = if (decimalPart == null) literal else literal.substring(0, decimalPart)
        val separators = grouped.filterNot(Char::isDigit).map { if (it == '.') '.' else ' ' }.distinct()
        if (separators.size > 1 || separators.singleOrNull() == '.' && decimalPart?.let { literal[it] == '.' } == true) return null
        val compact = literal.filterNot { it.isWhitespace() || it == '\u00a0' || it == '\u202f' }
        val decimal = compact.lastIndexOfAny(charArrayOf('.', ',')).takeIf { it >= 0 && compact.length - it - 1 in 1..2 }
        if (decimal == null && ',' in compact) return null
        val clean = if (decimal == null) compact.replace(".", "") else compact.substring(0, decimal).replace(".", "") + "." + compact.substring(decimal + 1)
        if (clean.length > 18) return null
        return Money(clean.toBigDecimalOrNull()?.stripTrailingZeros() ?: return null, currencyCode(leading.ifEmpty { trailing }), basis.single())
    }

    private fun literalDifferences(sources: List<OfferSource>): Pair<String, Boolean> {
        val mappings = sources.map { s -> s.excerpts.groupBy(OfferExcerpt::text) }
        val visible = sources.filter { it.excerpts.isNotEmpty() }
        val full = visible.size == sources.size && sources.none { it.gaps.isNotEmpty() }
        val same = full && sources.map { s -> s.excerpts.map { it.text } }.distinct().size == 1
        val common = mappings.map { it.keys }.reduce { a, b -> a.intersect(b) }
        var clipped = false
        val body = buildString {
            if (same) appendLine("Brak różnic w kolejności i treści odczytanych zapisów (po ujednoliceniu tekstu).")
            else {
                if (full && common.isNotEmpty() && sources.all { s -> s.excerpts.none { it.text !in common } }) {
                    appendLine("Wspólne brzmienie zapisów; sprawdź kolejność lub liczbę powtórzeń w źródłach.")
                }
                sources.forEachIndexed { index, source ->
                    val differing = source.excerpts.filterNot { it.text in common }
                    if (differing.isEmpty()) return@forEachIndexed
                    appendLine("Odmienne zapisy w [${index + 1}]:")
                    differing.take(12).forEach { q -> appendLine("  [${index + 1}, ${q.location}] ${q.text}") }
                    if (differing.size > 12) {
                        appendLine("  Pominięto ${differing.size - 12} kolejnych zapisów w zestawieniu.")
                        clipped = true
                    }
                }
            }
            if (common.isNotEmpty()) {
                appendLine("Zapisy wspólne (pierwsze odwołanie w każdym pliku):")
                common.take(6).forEach { value ->
                    val refs = mappings.mapIndexed { i, rows -> "[${i + 1}, ${rows.getValue(value).first().location}]" }.joinToString(" ")
                    appendLine("  $refs $value")
                }
                if (common.size > 6) appendLine("  Pokazano tylko 6 wspólnych zapisów z ${common.size}.")
            }
        }
        // Keep the PDF bound predictable with five sources, even under max-size UTF-8 input.
        if (body.encodeToByteArray().size > 100_000) {
            return "Nie pokazano dosłownych różnic: przekroczono limit raportu. Wybierz krótsze źródła." to true
        }
        return body.trimEnd() to (!full || clipped)
    }

    fun compare(sources: List<OfferSource>): Report {
        require(sources.size in MIN..MAX)
        var partial = sources.any { it.gaps.isNotEmpty() }
        val found = sources.map { source ->
            source.excerpts.mapNotNull { excerpt ->
                val m = labelled.matchEntire(excerpt.text) ?: return@mapNotNull null
                val key = label(m) ?: return@mapNotNull null
                val field = fields[key] ?: return@mapNotNull null
                val value = m.groupValues[2].trim()
                if (value.isBlank()) return@mapNotNull null
                field to Fact(key, value, excerpt, if (field == Field.PRICE) money(key, value) else null)
            }.groupBy({ it.first }, { it.second })
        }
        val factCount = found.sumOf { map -> map.values.sumOf { it.size } }
        val printedFields = Field.entries.filter { field -> found.any { field in it } }
        val literal = if (printedFields.isEmpty()) literalDifferences(sources) else null
        val (ancillary, ancillaryPartial) = if (literal == null) ancillaryDifferences(sources) else "" to false
        partial = partial || ancillaryPartial
        if (literal != null) {
            partial = partial || literal.second
        } else if (found.any { it.isEmpty() } || printedFields.none { field -> found.count { !it[field].isNullOrEmpty() } >= 2 }) {
            partial = true
        }
        val sourcesText = sources.mapIndexed { i, source ->
            val coverage = if (source.gaps.isEmpty()) "odczytane fragmenty: ${source.excerpts.size}"
            else "ograniczenia: " + source.gaps.joinToString("; ")
            val scope = if (source.name.endsWith(".pdf", ignoreCase = true)) " · tylko warstwa tekstowa PDF, bez OCR" else ""
            "${i + 1}. ${source.name} — $coverage$scope"
        }
        val fieldsText = printedFields.map { field ->
            val lines = mutableListOf(field.label)
            val amounts = mutableListOf<Pair<Int, Money>>()
            found.forEachIndexed { i, table ->
                val facts = table[field].orEmpty().distinctBy { fact -> fact.money ?: (fact.key to fact.value) }
                if (facts.isEmpty()) {
                    lines += "  [${i + 1}] Nie odnaleziono oznaczonego pola w odczytanym tekście."
                    partial = true
                } else {
                    if (facts.size > 1) {
                        partial = true
                        lines += "  [${i + 1}] Kilka różnych zapisów — nie wybrano wartości."
                    }
                    facts.take(3).forEach { fact ->
                        val ref = fact.excerpt.location
                        val quote = fact.excerpt.text
                        lines += "  [${i + 1}, $ref] $quote"
                    }
                    if (facts.size > 3) lines += "  [${i + 1}] Pozostałe zapisy: ${facts.size - 3} (pominięte w zestawieniu)."
                    if (field == Field.PRICE && facts.size == 1) facts.single().money?.let { amounts += (i + 1) to it }
                }
            }
            if (field == Field.PRICE) {
                val keys = amounts.map { it.second.currency to it.second.basis }.distinct()
                if (amounts.size == sources.size && keys.size == 1 && sources.all { it.gaps.isEmpty() }) {
                    val min = amounts.minOf { it.second.amount }
                    val result = amounts.filter { it.second.amount.compareTo(min) == 0 }.joinToString(", ") { "[${it.first}]" }
                    lines += "  Najniższa porównywalna cena z oznaczonych pól: $result · ${min.toPlainString().replace('.', ',')} ${keys.single().first} ${keys.single().second}."
                } else {
                    partial = true
                    lines += "  Nie wskazano najniższej ceny: potrzebne są kompletne dane i jednoznaczne kwoty w tej samej walucie oraz na tej samej podstawie netto lub brutto."
                }
            }
            lines.joinToString("\n")
        }
        val body = buildString {
            appendLine("PORÓWNANIE OFERT")
            appendLine(if (partial) "Zakres ograniczony — sprawdź braki i niejednoznaczności." else if (literal != null) "Zestawienie dosłowne." else "Zestawienie oznaczonych pól.")
            appendLine("Raport odtwarza zapisy z dokumentów. Nie ocenia prawdziwości ani atrakcyjności ofert.")
            if (literal == null) appendLine("Zakres pól: cena, dostawa, gwarancja, płatność, ważność. Wybrane warunki dodatkowe są cytowane dosłownie; reszty treści nie weryfikowano.")
            appendLine()
            appendLine("Źródła (numery w nawiasach):")
            sourcesText.forEach { appendLine(it) }
            appendLine()
            if (literal != null) {
                appendLine("Nie odnaleziono znanych etykiet. Poniżej dosłowne różnice, bez wniosków o znaczeniu.")
                appendLine(literal.first)
            }
            fieldsText.forEach { appendLine(it); appendLine() }
            if (ancillary.isNotEmpty()) appendLine(ancillary)
        }.trimEnd()
        require(body.encodeToByteArray().size <= 120_000)
        return Report(body, partial, factCount)
    }
}
