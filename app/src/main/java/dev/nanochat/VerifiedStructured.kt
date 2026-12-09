package dev.nanochat

/** Offline table operations and field-level provenance. An unparsed clause never counts as proof. */
internal object VerifiedStructured {
    private val row = Regex("""\(\s*([0-9]{1,24})\s*,\s*(-?\d{1,12})\s*\)""")
    private val rows = Regex("""(?iu)^Przetwórz rekordy\s*\(kod,\s*liczba\):\s*(.+)$""")
    private val order = Regex("""(?iu)^Odrzuć rekordy z liczbą (-?\d{1,12}),\s*posortuj pozostałe (rosnąco|malejąco) po liczbie,\s*przy remisie (rosnąco|malejąco) po kodzie$""")
    private val output = Regex("""(?iu)^Zwróć (?:tylko|wyłącznie) tablicę JSON kodów jako tekst zachowujący zera$""")
    private val sourceTask = Regex(
        """(?isu)^\[([A-Z])\]\s+(.+?)\s+\[([A-Z])\]\s+(.+?)\s+Priorytet\s+([A-Z]),\s*a gdy\s+([A-Z])\s+wprost mówi, że wartość pozostaje bez zmian, podaj wartość i źródło z\s+([A-Z])\.\s+(Pole [\p{L}]+ ma być null\.\s+)?Zwróć (?:tylko|wyłącznie) obiekt JSON:\s+([\p{L}, ]+)\.\s*zrodla to obiekt z tymi trzema kluczami i wartościami\s+([A-Z])\s+albo\s+([A-Z]);\s*wskaż, w której notatce znalazła się wartość lub informacja o jej braku[.]?$""",
    )
    private val sourceField = Regex("""(?iu)^(termin|osoba|właściciel|godzina)\s*:?\s+(.+)$""")
    private val timeUnknown = Regex("""(?iu)^(?:godziny nie ustalono|godziny nie podano|nie ustalono godziny)$""")
    private val header = Regex("""(?iu)^(?:Wstępny plan|Zatwierdzona korekta|Plan|Korekta|Notatka)\s*:\s*""")
    private val needNull = Regex("""(?iu)^Pole ([\p{L}]+) ma być null\.$""")
    private val stableFields = setOf("termin", "osoba", "godzina")
    private val citationValue = Regex("""[\p{L}\p{N}][\p{L}\p{N} :/-]{0,62}""")

    fun answer(input: String): String? = sort(input) ?: source(input)

    private data class Row(val code: String, val number: Long)

    private fun sort(input: String): String? {
        if (input.length !in 60..6000) return null
        val parts = input.split(Regex("""[.!?](?=\s+|$)|\n""")).map(String::trim).filter(String::isNotEmpty)
            .filterNot { it.equals("Bez internetu", true) || it.equals("Nie używaj internetu", true) }
        if (parts.size != 3 || !output.matches(parts[2])) return null
        val list = rows.matchEntire(parts[0])?.groupValues?.get(1) ?: return null
        val policy = order.matchEntire(parts[1]) ?: return null
        val tuples = row.findAll(list).toList().takeIf { it.size in 1..120 } ?: return null
        var position = 0
        val entries = tuples.mapIndexed { i, tuple ->
            val gap = list.substring(position, tuple.range.first).trim()
            if (gap != (if (i == 0) "" else ",")) return null
            position = tuple.range.last + 1
            Row(tuple.groupValues[1], tuple.groupValues[2].toLong())
        }
        if (list.substring(position).isNotBlank() || entries.map { it.code }.toSet().size != entries.size) return null
        val remove = policy.groupValues[1].toLong()
        val primary = if (policy.groupValues[2].equals("malejąco", true)) compareByDescending<Row> { it.number }
            else compareBy<Row> { it.number }
        val ordered = entries.filter { it.number != remove }.sortedWith(
            if (policy.groupValues[3].equals("malejąco", true)) primary.thenByDescending { it.code } else primary.thenBy { it.code },
        )
        return ordered.joinToString(",", "[", "]") { "\"" + it.code + "\"" }
    }

    private sealed interface State {
        data class Value(val value: String) : State
        data object Unchanged : State
        data object Unknown : State
    }

    private fun key(raw: String) = if (raw.equals("właściciel", true)) "osoba" else raw.lowercase()

    private fun evidence(body: String): Map<String, State>? {
        val chunks = body.trim().trimEnd('.').replaceFirst(header, "").split(Regex("""\s*;\s*|,\s+|\.\s+"""))
        if (chunks.size !in 1..3) return null
        val out = linkedMapOf<String, State>()
        for (c in chunks) {
            val part = c.trim()
            val m = sourceField.matchEntire(part)
            val (key, state) = if (timeUnknown.matches(part)) "godzina" to State.Unknown else {
                if (m == null) return null
                val value = m.groupValues[2].trim()
                val status = when {
                    value.equals("bez zmian", true) -> State.Unchanged
                    value.equals("nie ustalono", true) || value.equals("nie podano", true) -> State.Unknown
                    citationValue.matches(value) && !Regex("""(?iu)\b(?:brak|nie|chyba|lub|albo|null|zmian)\b""").containsMatchIn(value) -> State.Value(value)
                    else -> return null
                }
                key(m.groupValues[1]) to status
            }
            if (out.put(key, state) != null) return null
        }
        return out
    }

    private fun source(input: String): String? {
        if (input.length !in 100..3800) return null
        val m = sourceTask.matchEntire(input) ?: return null
        val (left, firstBody, right, secondBody, priority, unchangedSource, earlier, requiredNull, outputKeys, citedA) = m.destructured
        val citedB = m.groupValues[11]
        if (left == right || priority != right || unchangedSource != right || earlier != left ||
            setOf(citedA, citedB) != setOf(left, right) || citedA == citedB) return null
        val keys = outputKeys.split(Regex("""\s*,\s*|\s+i\s+""")).map(String::trim)
        val fields = keys.filterNot { it == "zrodla" }
        if (keys.size != 4 || fields.toSet() != stableFields) return null
        val expectedNull = if (requiredNull.isBlank()) null
            else needNull.matchEntire(requiredNull.trim())?.groupValues?.get(1)?.takeIf { it in stableFields } ?: return null
        val before = evidence(firstBody) ?: return null
        val after = evidence(secondBody) ?: return null
        val values = linkedMapOf<String, JsonValue>()
        val provenance = linkedMapOf<String, JsonValue>()
        for (field in fields) {
            // Omission is not permission to inherit a value. Only a documented "bez zmian" is.
            val current = after[field] ?: return null
            val (value, label) = if (current == State.Unchanged) (before[field] ?: return null) to left else current to right
            val rendered = when (value) {
                is State.Value -> JsonValue.Str(value.value)
                State.Unknown -> JsonValue.Scalar("null")
                State.Unchanged -> return null
            }
            if (expectedNull == field && value != State.Unknown) return null
            values[field] = rendered
            provenance[field] = JsonValue.Str(label)
        }
        values["zrodla"] = JsonValue.Obj(provenance)
        return StrictJson.printed(JsonValue.Obj(values))
    }
}
