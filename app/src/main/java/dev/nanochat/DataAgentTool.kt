package dev.nanochat

import java.math.BigDecimal
import java.security.MessageDigest

/** Local CSV analysis. File contents are values only; no formula, script or model execution. */
internal object DataAgentTool {
    private const val LIMIT_BYTES = 128 * 1024
    private const val LIMIT_ROWS = 1000
    private const val LIMIT_COLUMNS = 60
    private const val LIMIT_CELL = 16_384
    private const val LIMIT_REPORT = 11_800
    private val filename = Regex("""(?iu)^[^/\\:\p{Cntrl}]{1,96}\.csv$""")
    private val decimal = Regex("""[+-]?(?:[0-9]{1,24}|[0-9]{1,3}(?:[ \u00A0\u202F][0-9]{3}){1,7})(?:[,.][0-9]{1,12})?""")
    private val separators = listOf(';', ',', '\t')

    private enum class Op(val key: String, val title: String, val fields: List<String>) {
        PROFILE("profile", "Profil CSV", listOf("op", "source")),
        GROUP("group", "Grupowanie CSV", listOf("op", "source", "key", "value")),
        RECONCILE("reconcile", "Uzgodnienie dwóch CSV", listOf("op", "source", "other", "key")),
    }
    private data class Request(val op: Op, val fields: Map<String, String>) {
        val names get() = listOfNotNull(fields["source"], fields["other"])
    }
    private data class Record(val number: Int, val line: Int, val fields: List<String>)
    private data class Csv(
        val name: String, val hash: String, val bytes: Int, val delimiter: Char?,
        val names: List<String>, val records: List<Record>
    ) {
        fun column(label: String): Int {
            val matches = names.indices.filter { names[it] == label }
            require(matches.size == 1) { "Kolumna jest niedostępna lub niejednoznaczna. Użyj dokładnego, unikatowego nagłówka." }
            return matches.single()
        }
        fun checkSchema() {
            require(names.none(String::isBlank) && names.toSet().size == names.size) {
                "Kolumny muszą mieć niepuste, różne nagłówki. Sprawdź najpierw profil CSV."
            }
            records.firstOrNull { it.fields.size != names.size }?.let {
                error("Niejednakowa liczba kolumn: rekord ${it.number}, linia ${it.line}; oczekiwano ${names.size}, odczytano ${it.fields.size}.")
            }
        }
    }

    private fun request(input: String): Request {
        require(input.length in 2..1500) { "Polecenie danych powinno być krótkim obiektem JSON." }
        val fields = (StrictJson.parse(input) as? JsonValue.Obj)?.fields ?: error("Wymagany obiekt JSON.")
        val op = Op.entries.firstOrNull { it.key == (fields["op"] as? JsonValue.Str)?.value }
            ?: error("Operacje Pracowni danych: profile, group lub reconcile.")
        require(fields.keys == op.fields.toSet()) { "Pola dla ${op.key}: ${op.fields.joinToString(", ")}." }
        val values = op.fields.associateWith { key ->
            val value = (fields[key] as? JsonValue.Str)?.value ?: error("Pole $key musi zawierać tekst.")
            when (key) {
                "source", "other" -> require(filename.matches(value) && value.none(::unsafe)) { "Podaj dokładną nazwę lokalnego pliku CSV, bez ścieżki." }
                "key", "value" -> require(value.length in 1..96 && value.isNotBlank() && value.none(::unsafe)) { "Podaj dokładny nagłówek kolumny." }
            }
            value
        }
        require(values["other"] == null || values["other"] != values["source"]) { "Wybierz dwa różne pliki CSV." }
        return Request(op, values)
    }

    fun canonical(input: String): String = request(input).fields.entries
        .joinToString(",", "{", "}") { (key, value) -> "\"$key\":" + StrictJson.printed(JsonValue.Str(value)) }
        .also { require(it.length <= 500) { "Nazwy plików lub kolumn są za długie do planu." } }

    fun files(input: String): List<String> = request(input).names

    /** Same exact, actionable labels as the analyzer; suitable for guided forms on IO. */
    fun columns(text: String): List<String> = parseCsv("", text).also(Csv::checkSchema).names.filter {
        it.length in 1..96 && it.none(::unsafe)
    }

    fun run(input: String, read: (String) -> String): String {
        val req = request(input)
        val data = req.names.map { name -> parseCsv(name, read(name)) }
        val report = Report()
        report.line("# ${req.op.title}")
        report.line()
        report.line("Analiza lokalna, bez modelu. Formuły i kod odczytano wyłącznie jako tekst.")
        report.line("Rekord 1 to nagłówek; podane linie są fizycznymi liniami pliku, licząc od 1.")
        data.forEachIndexed { index,csv ->
            val delimiter = when (csv.delimiter) {
                ';' -> "średnik"
                ',' -> "przecinek"
                '\t' -> "tabulator"
                else -> "jedna kolumna (brak separatora w nagłówku)"
            }
            val label = if (data.size == 2) (if (index == 0) "A: " else "B: ") else ""
            report.line("- $label${report.text(csv.name, 100)}: ${csv.records.size} rekordów danych, ${csv.bytes} B tekstu UTF-8, separator: $delimiter.")
            report.line("  SHA-256 tekstu UTF-8: ${csv.hash}")
        }
        report.line()
        when (req.op) {
            Op.PROFILE -> profile(data.single(), report)
            Op.GROUP -> group(data.single(), req.fields.getValue("key"), req.fields.getValue("value"), report)
            Op.RECONCILE -> reconcile(data[0], data[1], req.fields.getValue("key"), report)
        }
        return report.finish()
    }

    private fun parseCsv(name: String, original: String): Csv {
        require(original.length <= LIMIT_BYTES) { "Plik CSV przekracza 128 KiB." }
        val bytes = original.encodeToByteArray()
        require(bytes.size <= LIMIT_BYTES) { "Plik CSV przekracza 128 KiB." }
        val input = original.removePrefix("\uFEFF")
        require(input.isNotBlank() && '\u0000' !in input) { "Plik CSV jest pusty albo nie zawiera poprawnego tekstu." }
        val delimiter = inferDelimiter(input)
        val separator = delimiter ?: ';'
        val records = mutableListOf<Record>()
        val cell = StringBuilder()
        val row = mutableListOf<String>()
        var state = 0 // 0 field start, 1 unquoted, 2 quoted, 3 after closing quote
        var i = 0
        var line = 1
        var rowLine = 1
        var meaningful = false
        fun endCell() {
            require(row.size < LIMIT_COLUMNS) { "CSV przekracza limit 60 kolumn (linia $rowLine)." }
            row += cell.toString()
            cell.setLength(0)
            state = 0
        }
        fun endRow() {
            if (meaningful || cell.isNotBlank() || row.isNotEmpty()) {
                endCell()
                require(records.size <= LIMIT_ROWS) { "CSV przekracza 1000 rekordów danych. Podziel plik przed analizą." }
                records += Record(records.size + 1, rowLine, row.toList())
            } else { cell.setLength(0); state = 0 }
            row.clear()
            meaningful = false
        }
        fun append(c: Char) {
            require(cell.length < LIMIT_CELL) { "Komórka przekracza limit $LIMIT_CELL znaków (linia $rowLine)." }
            cell.append(c)
        }
        while (i < input.length) {
            val c = input[i++]
            if (c == '\n' || c == '\r') {
                if (state == 2) {
                    append(c)
                    if (c == '\r' && input.getOrNull(i) == '\n') { append('\n'); i++ }
                } else {
                    if (c == '\r' && input.getOrNull(i) == '\n') i++
                    endRow()
                    rowLine = line + 1
                }
                line++
                continue
            }
            when (state) {
                2 -> if (c != '"') append(c) else if (input.getOrNull(i) == '"') { append('"'); i++ } else state = 3
                3 -> when (c) {
                    separator -> endCell()
                    ' ' -> Unit // common hand-edited CSV padding after a closing quote
                    else -> error("Nieoczekiwany znak po zamknięciu cudzysłowu (linia $line).")
                }
                else -> when (c) {
                    separator -> { meaningful = true; endCell() }
                    '"' -> {
                        require(state == 0) { "Cudzysłów w niecytowanym polu (linia $line)." }
                        meaningful = true
                        state = 2
                    }
                    else -> { append(c); state = 1 }
                }
            }
        }
        require(state != 2) { "Niedomknięty cudzysłów w rekordzie od linii $rowLine." }
        endRow()
        val header = records.firstOrNull()?.fields ?: error("Brak nagłówka CSV.")
        return Csv(name, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
            bytes.size, delimiter, header, records.drop(1))
    }

    /** Inspect only the first non-empty logical record; quoted separators aren't candidates. */
    private fun inferDelimiter(input: String): Char? {
        val counts = IntArray(separators.size)
        var quoted = false
        var active = false
        var i = 0
        while (i < input.length) {
            val c = input[i++]
            if (c == '"') {
                active = true
                if (quoted && input.getOrNull(i) == '"') i++ else quoted = !quoted
            } else if (!quoted) {
                val index = separators.indexOf(c)
                if (index >= 0) { counts[index]++; active = true }
                else if (c == '\r' || c == '\n') { if (active) break }
                else if (!c.isWhitespace()) active = true
            }
        }
        val top = counts.maxOrNull() ?: 0
        if (top == 0) return null
        require(counts.count { it == top } == 1) {
            "Nagłówek ma niejednoznaczny separator. Użyj jednego separatora i otocz kolumny zawierające inne separatory cudzysłowem."
        }
        return separators[counts.indexOf(top)]
    }

    private fun number(raw: String): BigDecimal? {
        val value = raw.trim()
        if (value.length > 42 || !decimal.matches(value)) return null
        return value.replace(" ", "").replace("\u00A0","").replace("\u202F","").replace(',', '.').toBigDecimalOrNull()
    }

    private fun printable(value: BigDecimal?) = value?.stripTrailingZeros()?.toPlainString()?.replace('.', ',') ?: "—"

    private fun profile(csv: Csv, report: Report) {
        val malformed = csv.records.filter { it.fields.size != csv.names.size }
        val exact = csv.records.groupBy { it.fields }.values.filter { it.size > 1 }
        val dupNames = csv.names.groupingBy { it }.eachCount().filterValues { it > 1 }
        val emptyNames = csv.names.count(String::isBlank)
        val missing = IntArray(csv.names.size)
        val numeric = IntArray(csv.names.size)
        val other = IntArray(csv.names.size)
        val extra = csv.records.sumOf { (it.fields.size - csv.names.size).coerceAtLeast(0) }
        csv.records.forEach { row ->
            csv.names.indices.forEach { i ->
                val value = row.fields.getOrNull(i)
                if (value.isNullOrBlank()) missing[i]++
                else if (number(value) != null) numeric[i]++ else other[i]++
            }
        }
        report.line("Kolumny: ${csv.names.size}; nagłówki puste: $emptyNames; powielone nazwy nagłówków: ${dupNames.size}.")
        report.line("Braki w komórkach: ${missing.sum()}; rekordy o innej szerokości: ${malformed.size}; nadmiarowe komórki: $extra.")
        report.line("Identyczne rekordy: ${exact.sumOf { it.size - 1 }} powtórzeń ponad pierwszy zapis (${exact.size} zestawów).")
        report.line("Brak to pusta lub biała komórka, także pole niewystępujące w krótszym rekordzie.")
        report.line()
        report.line("## Schemat i braki według kolumn")
        csv.names.forEachIndexed { index, name ->
            val category = when {
                numeric[index] > 0 && other[index] > 0 -> "mieszana"
                numeric[index] > 0 -> "liczbowa"
                other[index] > 0 -> "tekstowa"
                else -> "pusta"
            }
            report.line("- ${index + 1}. ${report.text(name)}: $category; brak ${missing[index]}, liczby ${numeric[index]}, tekst ${other[index]}.")
        }
        if (malformed.isNotEmpty()) {
            report.line("## Rekordy o innej szerokości")
            report.sample(malformed) { row ->
                "- ${location(row)}: ${row.fields.size} kolumn zamiast ${csv.names.size}."
            }
        }
        if (exact.isNotEmpty()) {
            report.line("## Powtórzone rekordy")
            report.sample(exact) { rows -> "- " + report.reference(rows) }
        }
    }

    private data class Bucket(
        var count: Int = 0, var used: Int = 0, var missing: Int = 0, var invalid: Int = 0,
        var sum: BigDecimal = BigDecimal.ZERO, var min: BigDecimal? = null, var max: BigDecimal? = null
    ) {
        fun add(raw: String) {
            count++
            if (raw.isBlank()) { missing++; return }
            val n = number(raw)
            if (n == null) { invalid++; return }
            used++
            sum += n
            min = min?.min(n) ?: n
            max = max?.max(n) ?: n
        }
    }

    private fun group(csv: Csv, groupKey: String, amount: String, report: Report) {
        csv.checkSchema()
        val ki = csv.column(groupKey)
        val ai = csv.column(amount)
        val buckets = linkedMapOf<String, Bucket>()
        val noKey = mutableListOf<Record>()
        val unusable = mutableListOf<Record>()
        csv.records.forEach { row ->
            val key = row.fields[ki]
            val raw = row.fields[ai]
            if (key.isBlank()) noKey += row else {
                val bucket = buckets.getOrPut(key) { Bucket() }
                bucket.add(raw)
                if (raw.isNotBlank() && number(raw) == null) unusable += row
            }
        }
        report.line("Klucz grupy: ${report.text(groupKey)}; wartość: ${report.text(amount)}.")
        report.line("Liczba grup: ${buckets.size}; rekordy bez grupy: ${noKey.size}; użyte liczby: ${buckets.values.sumOf { it.used }}.")
        report.line("Puste wartości w grupach: ${buckets.values.sumOf { it.missing }}; nieliczbowe wartości w grupach: ${unusable.size}.")
        if (noKey.isNotEmpty() || unusable.isNotEmpty() || buckets.values.any { it.missing > 0 }) {
            report.line("> Wynik częściowy: obliczenia nie obejmują rekordów bez grupy lub poprawnej wartości liczbowej.")
        }
        report.line("Suma wszystkich liczb z niepustym kluczem: ${printable(buckets.values.takeIf { list -> list.any { it.used > 0 } }
            ?.fold(BigDecimal.ZERO) { acc, bucket -> acc + bucket.sum })}.")
        report.line("Liczby dziesiętne liczone dokładnie. Braki i nieliczbowe komórki pominięto, nie zastąpiono ich zerami.")
        report.line("Grupy rozróżniają wielkość liter i znaki odstępu.")
        report.line()
        report.line("## Wyniki według grup")
        report.sample(buckets.entries.toList()) { (key, b) ->
            "- ${report.text(key)}: rekordy ${b.count}, użyte ${b.used}, puste ${b.missing}, nieliczbowe ${b.invalid}; suma ${printable(b.sum.takeIf { b.used > 0 })}, min ${printable(b.min)}, max ${printable(b.max)}."
        }
        if (noKey.isNotEmpty()) report.line("- Brak grupy: ${report.reference(noKey)}.")
        if (unusable.isNotEmpty()) report.line("- Nieliczbowe: ${report.reference(unusable)}.")
    }

    private data class Change(val key: String, val first: Record, val second: Record, val fields: List<Triple<String,String,String>>)
    private fun reconcile(a: Csv, b: Csv, key: String, report: Report) {
        a.checkSchema(); b.checkSchema()
        val ai = a.column(key); val bi = b.column(key)
        val emptyA = a.records.filter { it.fields[ai].isBlank() }
        val emptyB = b.records.filter { it.fields[bi].isBlank() }
        val left = a.records.filterNot { it.fields[ai].isBlank() }.groupBy { it.fields[ai] }
        val right = b.records.filterNot { it.fields[bi].isBlank() }.groupBy { it.fields[bi] }
        val dupA = left.filterValues { it.size > 1 }
        val dupB = right.filterValues { it.size > 1 }
        val blocked = dupA.keys + dupB.keys
        val onlyA = left.keys.filter { it !in right && it !in blocked }
        val onlyB = right.keys.filter { it !in left && it !in blocked }
        val paired = left.keys.filter { it in right && it !in blocked }
        val fields = a.names.filter { it in b.names && it != key }
        val selectors = fields.map { Triple(it, a.column(it), b.column(it)) }
        val changes = paired.mapNotNull { id ->
            val first = left.getValue(id).single()
            val second = right.getValue(id).single()
            val values = selectors.mapNotNull { (label, i, j) ->
                val x = first.fields[i]; val y = second.fields[j]
                if (x != y) Triple(label,x,y) else null
            }
            if (values.isEmpty()) null else Change(id,first,second,values)
        }
        report.line("Klucz dopasowania: ${report.text(key)}. Liczą się dokładne wartości (w tym zera wiodące, spacje i wielkość liter).")
        if (fields.isNotEmpty())
            report.line("Dopasowane pojedyncze klucze: ${paired.size}; zmienione rekordy: ${changes.size}; bez zmian w porównanych kolumnach: ${paired.size - changes.size}.")
        else report.line("Dopasowane pojedyncze klucze: ${paired.size}; brak wspólnych pól wartości do porównania.")
        report.line("Tylko w A: ${onlyA.size}; tylko w B: ${onlyB.size}.")
        report.line("Duplikaty klucza: A ${dupA.size} (${dupA.values.sumOf { it.size }} rekordów), B ${dupB.size} (${dupB.values.sumOf { it.size }} rekordów).")
        report.line("Wykluczone klucze przez duplikaty: ${blocked.size}; rekordy bez klucza: A ${emptyA.size}, B ${emptyB.size}.")
        report.line("Porównane wspólne kolumny poza kluczem: ${fields.size}.")
        val schemaA = a.names.filterNot { it in b.names }
        val schemaB = b.names.filterNot { it in a.names }
        if (blocked.isNotEmpty() || emptyA.isNotEmpty() || emptyB.isNotEmpty() || schemaA.isNotEmpty() || schemaB.isNotEmpty() || fields.isEmpty()) {
            report.line("> Wynik częściowy: porównano tylko jednoznaczne klucze i wspólne kolumny.")
        }
        if (schemaA.isNotEmpty() || schemaB.isNotEmpty()) {
            report.line("Schematy się różnią: kolumn poza porównaniem A ${schemaA.size}, B ${schemaB.size}.")
            report.line("- Kolumny tylko w A: " + schemaA.take(8).joinToString(", ") { report.text(it) }.ifBlank { "—" })
            report.line("- Kolumny tylko w B: " + schemaB.take(8).joinToString(", ") { report.text(it) }.ifBlank { "—" })
            if (schemaA.size > 8 || schemaB.size > 8) report.markShort()
        }
        if (fields.isEmpty()) report.line("Nie ma wspólnych kolumn do porównania treści; liczniki opisują wyłącznie dopasowanie kluczy.")
        report.line()
        if (blocked.isNotEmpty()) {
            report.line("## Klucze wykluczone przez duplikaty")
            report.sample(blocked.toList()) { id ->
                "- ${report.text(id)} · A: ${report.reference(left[id].orEmpty())} · B: ${report.reference(right[id].orEmpty())}."
            }
        }
        if (emptyA.isNotEmpty() || emptyB.isNotEmpty()) {
            report.line("## Rekordy bez klucza")
            report.line("- A: ${report.reference(emptyA)}. B: ${report.reference(emptyB)}.")
        }
        fun unmatched(ids: List<String>, side: String, records: Map<String,List<Record>>) {
            if (ids.isEmpty()) return
            report.line("## Tylko w $side")
            report.sample(ids) { id -> "- ${report.text(id)}: ${location(records.getValue(id).single())}." }
        }
        unmatched(onlyA,"A",left); unmatched(onlyB,"B",right)
        if (changes.isNotEmpty()) {
            report.line("## Zmienione rekordy")
            report.sample(changes) { change ->
                if (change.fields.size > 5) report.markShort()
                val delta = change.fields.take(5).joinToString("; ") { (name,x,y) ->
                    "${report.text(name,40)}: ${report.text(x,42)} → ${report.text(y,42)}"
                }
                "- ${report.text(change.key)} · A ${location(change.first)} / B ${location(change.second)} · $delta."
            }
        }
    }

    private fun location(row: Record) = "rek. ${row.number} (linia ${row.line})"
    private fun unsafe(c: Char) = c.isISOControl() || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'

    private class Report {
        private val body = StringBuilder()
        private var shortened = false
        private var budgetReached = false
        fun markShort() { shortened = true }
        fun line(text: String = "") {
            if (budgetReached) return
            if (body.length + text.length + 1 > LIMIT_REPORT - 155) {
                budgetReached = true
                markShort()
            } else body.appendLine(text)
        }
        fun <T> sample(items: List<T>, count: Int = 20, format: (T)->String) {
            items.take(count).forEach { line(format(it)) }
            if (items.size > count) markShort()
        }
        fun reference(rows: List<Record>): String {
            if (rows.size > 6) markShort()
            return rows.take(6).joinToString(", ", transform = ::location).ifBlank { "—" }
        }
        fun text(input: String, limit: Int = 72): String {
            if (input.isBlank()) return "„∅”"
            val selected = input.take(limit).dropLastWhile(Char::isHighSurrogate)
            if (selected.length < input.length) markShort()
            val escaped = buildString {
                selected.forEach { c ->
                    when {
                        c == '\r' || c == '\n' -> append('↵')
                        c == '\t' -> append('⇥')
                        unsafe(c) -> append('�')
                        c in "{}[]<>()*_`~#|!&\\" -> {
                            if (c == '<') append('‹')
                            else if (c == '>') append('›')
                            else { append('\\'); append(c) }
                        }
                        else -> append(c)
                    }
                }
            }
            return "„$escaped${if (selected.length < input.length) "…" else ""}”"
        }
        fun finish() = body.toString().trimEnd() +
            if (shortened) "\n\nWidok został skrócony (próbki rekordów lub tekst komórek). Liczniki obejmują cały odczytany plik." else ""
    }
}
