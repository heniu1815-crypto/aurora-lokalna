package dev.nanochat

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CancellationException

/** Deterministic check of textual evidence, not a contractual/compliance verdict. */
internal object ChecklistAgentTool {
    const val MAX_DOCUMENTS = 6
    const val MAX_CRITERIA = 30
    private const val REQUIREMENTS_CHARS = 15_000
    private const val SOURCE_CHARS = 48_000
    private const val SOURCE_LINES = 3_000
    private const val REPORT_LIMIT = 11_950
    private const val REPORT_FOOTER = 240
    private const val QUOTE_CHARS = 190
    private const val MAX_EXAMPLES = 3

    private val checklist = Regex("""^[-*+]\s+\[[ xX]\]\s+""")
    private val bullet = Regex("""^[-*+]\s+""")
    private val heading = Regex("""^#{1,6}\s+.+$""")
    private val named = Regex("""^\[([^\[\]]+)\]\s*::\s*(.*)$""")
    private val pageMarker = Regex("""(?iu)^\s*(?:#{1,6}\s+)?(?:strona|page)\s+(\d{1,5})\s*$""")
    private val negative = Regex("""(?iu)(?<![\p{L}\p{N}])(?:nie|brak|bez|odmowa|niedost[ęe]pn\p{L}*|wyklucz\p{L}*|wyj[ąa]t\p{L}*|not|no|without|except|unavailable)(?![\p{L}\p{N}])""")
    private val mdChars = setOf('\\', '`', '*', '_', '{', '}', '[', ']', '(', ')', '#', '+', '!', '|', '~', '=')

    private data class Input(val requirements: String, val documents: List<String>)
    private data class Criterion(val label: String, val phrase: String, val needle: String)
    private data class Row(val number: Int, val page: Int?, val text: String, val canonical: String)
    private data class Document(
        val file: String,
        val rows: List<Row>,
        val measuredText: String?,
        val partial: Boolean,
        val available: Boolean,
    )
    private data class Match(val file: String, val row: Row, val start: Int, val end: Int, val caution: Boolean)
    private data class Checked(
        val criterion: Criterion,
        val count: Int,
        val documents: Int,
        val caution: Boolean,
        val examples: List<Match>,
    )
    private data class Folded(val text: String, val starts: IntArray? = null, val ends: IntArray? = null)
    private data class Display(val text: String, val shortened: Boolean)

    fun canonical(input: String): String = json(parse(input))

    private fun json(spec: Input): String {
        fun str(value: String) = StrictJson.printed(JsonValue.Str(value))
        return "{\"requirements\":" + str(spec.requirements) +
            ",\"documents\":" + spec.documents.joinToString(",", "[", "]", transform = ::str) + "}"
    }

    /** Source list for plan validation or user disclosure; never discovers new filenames. */
    fun files(input: String): List<String> = parse(input).let { listOf(it.requirements) + it.documents }

    fun run(input: String, read: (String) -> String): String {
        val spec = parse(input)
        val raw = try { read(spec.requirements) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error("Nie udało się odczytać pliku wymagań. Sprawdź jego nazwę i dostępność w projekcie.") }
        require(raw.length <= REQUIREMENTS_CHARS) { "Plik wymagań przekracza 15 000 znaków. Podziel go na części." }
        val requirements = criteria(raw)
        val documents = spec.documents.map { file ->
            val text = try { read(file) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            if (text == null) Document(file, emptyList(), null, partial = false, available = false)
            else projection(file, text)
        }
        val outcomes = requirements.map { evaluate(it, documents) }
        return report(spec, raw, documents, outcomes)
    }

    private fun parse(raw: String): Input {
        require(raw.length in 2..3500) { "Podaj JSON z plikiem wymagań i listą dokumentów, bez dodatkowego tekstu." }
        val root = try { StrictJson.parse(raw) as? JsonValue.Obj }
        catch (_: Exception) { null }
        require(root != null && root.fields.keys == setOf("requirements", "documents")) {
            "Użyj JSON-u: {\"requirements\":\"wymagania.md\",\"documents\":[\"oferta.txt\"]}."
        }
        fun name(value: JsonValue?): String {
            val text = (value as? JsonValue.Str)?.value.orEmpty()
            require(text.length in 4..100 && text.substringBeforeLast('.', "").isNotBlank() && text == text.trim() && text.none { it.isISOControl() || it == '/' || it == '\\' ||
                it in '\u2028'..'\u202e' || it in '\u2066'..'\u2069' || it == '\u061c' || it == '\u200e' || it == '\u200f' } &&
                text.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("txt", "md", "csv")) {
                "Podaj dokładną nazwę pliku z Plików projektu (.txt, .md, .csv), bez folderów."
            }
            return text
        }
        val requirements = name(root.fields["requirements"])
        val items = (root.fields["documents"] as? JsonValue.Arr)?.items.orEmpty()
        require(items.size in 1..MAX_DOCUMENTS) { "Wybierz od 1 do $MAX_DOCUMENTS dokumentów do sprawdzenia." }
        val documents = items.map(::name)
        val all = (listOf(requirements) + documents).map { it.lowercase(Locale.ROOT) }
        require(all.distinct().size == all.size) {
            "Plik wymagań i dokumenty do sprawdzenia muszą być różnymi plikami, bez powtórzeń."
        }
        return Input(requirements, documents).also {
            require(json(it).length <= 800) { "Lista nazw plików jest za długa. Wybierz mniej plików lub skróć nazwy." }
        }
    }

    private fun criteria(raw: String): List<Criterion> {
        val found = ArrayList<Criterion>()
        raw.removePrefix("\uFEFF").lineSequence().forEachIndexed { index, literal ->
            val text = literal.trim()
            if (text.isBlank() || heading.matches(text)) return@forEachIndexed
            val criterion = bullet.replaceFirst(checklist.replaceFirst(text, ""), "").trim()
            val explicit = named.matchEntire(criterion)
            require(explicit != null || !criterion.startsWith('[') || !criterion.contains("::")) {
                "Wiersz ${index + 1} pliku wymagań: użyj formatu [etykieta] :: fraza."
            }
            val label = (explicit?.groupValues?.get(1) ?: criterion).trim()
            val phrase = (explicit?.groupValues?.get(2) ?: criterion).trim()
            val needle = fold(phrase).text.trim()
            require(label.length in 1..170 && phrase.length in 1..170 && needle.length in 1..180 &&
                phrase.codePoints().anyMatch(Character::isLetterOrDigit) &&
                label.none { it.isISOControl() && it != '\t' }) {
                "Wiersz ${index + 1} pliku wymagań: wpisz etykietę i szukaną frazę z literą lub cyfrą, do 170 znaków."
            }
            require(found.size < MAX_CRITERIA) {
                "Maksymalnie $MAX_CRITERIA kryteriów w jednym raporcie. Podziel plik wymagań."
            }
            found += Criterion(label, phrase, needle)
        }
        require(found.isNotEmpty()) { "Plik wymagań jest pusty. Wpisz po jednej szukanej frazie w każdym wierszu." }
        return found
    }

    private fun projection(file: String, text: String): Document {
        var end = text.length
        if (end > SOURCE_CHARS) {
            // Keep only fully available physical lines. A prefix cannot create a fake word boundary.
            end = maxOf(text.lastIndexOf('\n', SOURCE_CHARS - 1), text.lastIndexOf('\r', SOURCE_CHARS - 1)) + 1
        }
        // Keep original separators for SHA-256, including CRLF/BOM where present.
        var position = 0
        var lineNumber = 0
        var page: Int? = null
        val rows = ArrayList<Row>()
        while (position < end && lineNumber < SOURCE_LINES) {
            var next = position
            while (next < end && text[next] != '\n' && text[next] != '\r') next++
            val line = text.substring(position, next).let { if (lineNumber == 0) it.removePrefix("\uFEFF") else it }
            position = next
            if (position < end && text[position] == '\r') position++
            if (position < end && text[position] == '\n') position++
            lineNumber++
            val marker = pageMarker.matchEntire(line)
            if (marker != null) {
                page = marker.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
            }
            if (line.isNotBlank()) rows += Row(lineNumber, page, line, fold(line).text)
        }
        return Document(file, rows, text.substring(0, position), position < text.length, true)
    }

    private fun evaluate(criterion: Criterion, documents: List<Document>): Checked {
        var matches = 0
        var sources = 0
        var denied = false
        val firsts = ArrayList<Match>()
        var firstNegative: Match? = null
        for (document in documents) {
            var first: Match? = null
            for (row in document.rows) {
                val index = wholeMatch(row.canonical, criterion.needle)
                if (index < 0) continue
                matches++
                val end = index + criterion.needle.length
                val around = row.canonical.substring(maxOf(0, index - 130), minOf(row.canonical.length, end + 100))
                val caution = negative.containsMatchIn(around)
                if (caution) denied = true
                if (first == null || caution && firstNegative == null) {
                    val hit = Match(document.file, row, index, end, caution)
                    if (first == null) first = hit
                    if (caution && firstNegative == null) firstNegative = hit
                }
            }
            first?.let { firsts += it; sources++ }
        }
        return Checked(criterion, matches, sources, denied,
            (listOfNotNull(firstNegative) + firsts).distinctBy { it.file to it.row.number }.take(MAX_EXAMPLES))
    }

    private fun wholeMatch(text: String, needle: String): Int {
        var from = 0
        while (from <= text.length - needle.length) {
            val start = text.indexOf(needle, from)
            if (start < 0) return -1
            val end = start + needle.length
            val leftOk = !word(needle.codePointAt(0)) || start == 0 || !word(text.codePointBefore(start))
            val rightOk = !word(needle.codePointBefore(needle.length)) || end == text.length || !word(text.codePointAt(end))
            if (leftOk && rightOk) return start
            from = start + 1
        }
        return -1
    }

    private fun mark(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

    private fun word(cp: Int): Boolean = Character.isLetterOrDigit(cp) || mark(cp)

    private fun fold(raw: String, includeOffsets: Boolean = false): Folded {
        val result = StringBuilder(raw.length)
        val starts = if (includeOffsets) mutableListOf<Int>() else null
        val ends = if (includeOffsets) mutableListOf<Int>() else null
        var i = 0
        while (i < raw.length) {
            val from = i
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            val whitespace = Character.isWhitespace(cp) || Character.isSpaceChar(cp)
            if (whitespace) {
                while (i < raw.length) {
                    val next = raw.codePointAt(i)
                    if (!Character.isWhitespace(next) && !Character.isSpaceChar(next)) break
                    i += Character.charCount(next)
                }
                result.append(' ')
                starts?.add(from); ends?.add(i)
            } else {
                while (i < raw.length && mark(raw.codePointAt(i))) i += Character.charCount(raw.codePointAt(i))
                if (cp < 128 && i == from + 1) {
                    result.append(raw[from].lowercaseChar())
                    starts?.add(from); ends?.add(i)
                } else {
                    val piece = Normalizer.normalize(raw.substring(from, i), Normalizer.Form.NFC).lowercase(Locale.ROOT)
                    result.append(piece)
                    if (includeOffsets) repeat(piece.length) { starts!!.add(from); ends!!.add(i) }
                }
            }
        }
        return Folded(result.toString(), starts?.toIntArray(), ends?.toIntArray())
    }

    private fun rawQuote(hit: Match): Pair<String, Boolean> {
        val text = hit.row.text
        if (text.length <= QUOTE_CHARS) return text to false
        val folded = fold(text, includeOffsets = true)
        val matchStart = folded.starts?.getOrNull(hit.start) ?: 0
        val matchEnd = folded.ends?.getOrNull(hit.end - 1) ?: minOf(text.length, matchStart + QUOTE_CHARS)
        var from = if (matchEnd - matchStart < QUOTE_CHARS) {
            (matchStart - (QUOTE_CHARS - (matchEnd - matchStart)) / 2).coerceIn(0, text.length - QUOTE_CHARS)
        } else matchStart
        if (text.getOrNull(from)?.isLowSurrogate() == true && from > 0) from--
        val to = minOf(text.length, from + QUOTE_CHARS)
        return text.substring(from, to).dropLastWhile(Char::isHighSurrogate) to true
    }

    private fun report(spec: Input, raw: String, documents: List<Document>, results: List<Checked>): String {
        var trimmed = false
        fun preview(value: String, cap: Int): String {
            val out = display(value, cap)
            if (out.shortened) trimmed = true
            return out.text
        }
        val sourceIds = documents.mapIndexed { i, document -> document.file to "D${i + 1}" }.toMap()
        val summary = buildString {
            appendLine("# Kontrola wymagań · dowody tekstowe")
            appendLine()
            appendLine("To kontrola fraz, nie ocena spełnienia wymagań. Trafienie może opisywać odmowę, wyłączenie lub obietnicę; brak trafienia nie jest dowodem niespełnienia.")
            appendLine("Dopasowanie całej frazy w obrębie jednego wiersza, bez rozróżniania wielkości liter; równoważny zapis Unicode i odstępy traktowane jednakowo.")
            appendLine("Wiersze liczone w pliku tekstowym. Numer strony, jeśli widoczny, pochodzi z nagłówka w pliku, nie z odczytu PDF.")
            if (documents.any { !it.available || it.partial })
                appendLine("> Wynik częściowy: niektórych dokumentów nie odczytano albo sprawdzono je tylko w granicach limitu.")
            appendLine()
            appendLine("## Zakres")
            appendLine("- Wymagania: ${preview(spec.requirements, 120)} · ${results.size} kryteriów · SHA-256 tekstu UTF-8: ${digest(raw)}")
            documents.forEach { doc ->
                val label = "${sourceIds.getValue(doc.file)} · " + preview(doc.file, 120)
                if (!doc.available) appendLine("- $label · niedostępny, pominięto odczyt.")
                else {
                    val measured = requireNotNull(doc.measuredText)
                    val range = when {
                        measured.isEmpty() && doc.partial -> "brak pełnego wiersza w limicie; pominięto treść"
                        measured.isBlank() -> "brak treści"
                        doc.partial -> "częściowo: do 48 000 znaków i 3 000 pierwszych wierszy"
                        else -> "cały plik tekstowy"
                    }
                    val what = if (doc.partial) "odczytanego zakresu" else "tekstu UTF-8"
                    appendLine("- $label · $range · SHA-256 $what: ${digest(measured)}")
                }
            }
            appendLine()
            appendLine("## Wyniki dla kryteriów")
        }
        val statuses = results.mapIndexed { i, item ->
            val c = item.criterion
            val label = preview(c.label, if (c.label == c.phrase) 112 else 64)
            val sought = if (c.label == c.phrase) "" else " (fraza: ${preview(c.phrase, 62)})"
            val status = when {
                item.count == 0 && documents.none { it.available } -> "Nie sprawdzono: brak dostępnych dokumentów."
                item.count == 0 -> "Brak dowodu tekstowego w sprawdzonym zakresie."
                else -> {
                    val hit = item.examples.first()
                    val location = sourceIds.getValue(hit.file) + ", wiersz ${hit.row.number}" +
                        (hit.row.page?.let { ", s. $it wg nagłówka" }.orEmpty())
                    "Trafienie tekstowe: wiersze ${item.count}, pliki ${item.documents} · $location." +
                        if (item.caution) " Możliwe zaprzeczenie lub ograniczenie." else ""
                }
            }
            "${i + 1}. **$label**$sought — $status\n"
        }
        var room = REPORT_LIMIT - summary.length - statuses.sumOf { it.length } - REPORT_FOOTER
        val examples = List(results.size) { ArrayList<String>() }
        var hidden = 0
        repeat(MAX_EXAMPLES) { ordinal ->
            results.forEachIndexed { i, item ->
                val hit = item.examples.getOrNull(ordinal) ?: return@forEachIndexed
                val (literal, clippedLine) = rawQuote(hit)
                if (clippedLine) trimmed = true
                val shown = preview(literal, 285)
                val page = hit.row.page?.let { ", s. $it wg nagłówka" }.orEmpty()
                val clipped = if (clippedLine) " (wycinek wiersza)" else ""
                val evidence = "   - ${preview(hit.file, 120)}, wiersz ${hit.row.number}$page$clipped: „$shown”\n"
                if (evidence.length <= room) {
                    examples[i] += evidence
                    room -= evidence.length
                } else hidden++
            }
        }
        val notDisplayed = results.sumOf { it.count } - examples.sumOf { it.size }
        return buildString {
            append(summary)
            statuses.forEachIndexed { i, status ->
                append(status)
                examples[i].forEach(::append)
            }
            if (hidden > 0 || notDisplayed > 0 || trimmed) {
                appendLine()
                append("Skrócono wyświetlanie; sprawdzano pełne frazy w opisanym zakresie.")
                if (notDisplayed > 0) append(" Dopasowane wiersze bez przytoczonego cytatu: $notDisplayed.")
                if (trimmed) append(" Niektóre etykiety, ścieżki lub wiersze pokazano we fragmencie.")
            }
        }.trimEnd().also { check(it.length < 12_000) { "Raport przekracza limit wyświetlania. Wybierz mniej dokumentów." } }
    }

    private fun display(value: String, cap: Int): Display {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            val piece = when {
                cp < 32 || cp in 127..159 || cp in 0x2028..0x202e || cp in 0x2066..0x2069 ||
                    cp == 0x061c || cp == 0x200e || cp == 0x200f ->
                    "[U+${cp.toString(16).uppercase(Locale.ROOT).padStart(4, '0')}]"
                cp == '<'.code -> "&lt;"
                cp == '>'.code -> "&gt;"
                cp == '&'.code -> "&amp;"
                cp <= Char.MAX_VALUE.code && cp.toChar() in mdChars -> "\\" + cp.toChar()
                else -> String(Character.toChars(cp))
            }
            if (out.length + piece.length > cap - 1) return Display(out.append('…').toString(), true)
            out.append(piece)
            i += Character.charCount(cp)
        }
        return Display(out.toString(), false)
    }

    private fun digest(raw: String): String = MessageDigest.getInstance("SHA-256").digest(raw.encodeToByteArray())
        .joinToString("") { "%02x".format(Locale.ROOT, it) }
}
