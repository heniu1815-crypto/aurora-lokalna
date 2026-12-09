package dev.nanochat

/**
 * Compares JSON fixtures for pure functions. Accepts no executable code, and does not
 * invoke a runner, claim code execution, or certify the origins of the observations.
 */
internal object CodeRegression {
    private const val MAX_JSON_CHARS = 32_768
    private const val MAX_CASES = 24
    private const val MAX_ARGS = 8
    private const val MAX_VALUE_DEPTH = 10
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")
    private val scalarLiterals = setOf("null", "true", "false")

    data class Case(val id: String, val args: List<JsonValue>, val expected: JsonValue)
    enum class Status { MATCH, MISMATCH, MISSING }
    data class Row(val id: String, val status: Status)
    data class Comparison(val rows: List<Row>) {
        val matched: Int get() = rows.count { it.status == Status.MATCH }
        val count: Int get() = rows.size
        // Intentionally unconditional: only a future trusted runner can provide execution evidence.
        val executionConfirmed: Boolean get() = false
        fun label(): String = "Zgodność danych: $matched/$count. Nie uruchomiono kodu ani nie potwierdzono pochodzenia wyników."
    }

    /** Source of expected values MUST be chosen independently of the answer being assessed. */
    fun fixtures(json: String): List<Case> {
        val root = objectFields(parse(json), setOf("cases"))
        val cases = (root.getValue("cases") as? JsonValue.Arr)?.items
            ?: error("Oczekiwano listy przypadków.")
        require(cases.size in 1..MAX_CASES) { "Podaj od 1 do $MAX_CASES przypadków." }
        val ids = HashSet<String>()
        return cases.map { raw ->
            val fields = objectFields(raw, setOf("id", "args", "expected"))
            val id = (fields.getValue("id") as? JsonValue.Str)?.value.orEmpty()
            require(idPattern.matches(id) && ids.add(id)) { "Identyfikatory przypadków muszą być poprawne i unikalne." }
            val args = (fields.getValue("args") as? JsonValue.Arr)?.items ?: error("Oczekiwano listy argumentów.")
            require(args.size <= MAX_ARGS) { "Za dużo argumentów funkcji." }
            args.forEach { validate(it) }
            val expected = fields.getValue("expected").also { validate(it) }
            Case(id, args, expected)
        }
    }

    /** Observations are supplied data, not an execution receipt. A missing key differs from JSON null. */
    fun compare(fixturesJson: String, observationsJson: String): Comparison {
        val cases = fixtures(fixturesJson)
        val actual = objectFields(parse(observationsJson), setOf("outputs")).getValue("outputs") as? JsonValue.Obj
            ?: error("Oczekiwano obiektu wyników.")
        val ids = cases.map(Case::id).toSet()
        require(actual.fields.keys.all { it in ids }) { "Wynik nie należy do żadnego z przypadków." }
        actual.fields.values.forEach { validate(it) }
        return Comparison(cases.map {
            val result = actual.fields[it.id]
            Row(it.id, when {
                result == null -> Status.MISSING
                equal(it.expected, result) -> Status.MATCH
                else -> Status.MISMATCH
            })
        })
    }

    private fun parse(json: String): JsonValue {
        require(json.length in 1..MAX_JSON_CHARS) { "Specyfikacja JSON przekracza dozwolony rozmiar." }
        return StrictJson.parse(json)
    }

    private fun objectFields(v: JsonValue, expected: Set<String>): Map<String, JsonValue> {
        val fields = (v as? JsonValue.Obj)?.fields ?: error("Oczekiwano obiektu JSON.")
        require(fields.keys == expected) { "Nieoczekiwane pola specyfikacji." }
        return fields
    }

    private fun validate(v: JsonValue, depth: Int = 0) {
        require(depth <= MAX_VALUE_DEPTH) { "Zbyt głęboka struktura wartości." }
        when (v) {
            is JsonValue.Obj -> {
                require(v.fields.size <= 128 && v.fields.keys.all { it.length <= 256 }) { "Obiekt JSON jest zbyt duży." }
                v.fields.values.forEach { validate(it, depth + 1) }
            }
            is JsonValue.Arr -> {
                require(v.items.size <= 256) { "Tablica JSON jest zbyt długa." }
                v.items.forEach { validate(it, depth + 1) }
            }
            is JsonValue.Str -> require(v.value.length <= 4096) { "Ciąg tekstu jest zbyt długi." }
            is JsonValue.Scalar -> if (v.raw !in scalarLiterals) {
                val n = v.raw.takeIf { it.length <= 80 }?.toBigDecimalOrNull()
                require(n != null && n.scale() in -1000..1000) { "Liczba przekracza limit zapisu." }
            } else Unit
        }
    }

    private fun equal(a: JsonValue, b: JsonValue): Boolean = when {
        a is JsonValue.Obj && b is JsonValue.Obj ->
            a.fields.keys == b.fields.keys && a.fields.all { (key, v) -> equal(v, b.fields.getValue(key)) }
        a is JsonValue.Arr && b is JsonValue.Arr ->
            a.items.size == b.items.size && a.items.indices.all { i -> equal(a.items[i], b.items[i]) }
        a is JsonValue.Scalar && b is JsonValue.Scalar ->
            if (a.raw in scalarLiterals || b.raw in scalarLiterals) a == b
            else a.raw.toBigDecimal().compareTo(b.raw.toBigDecimal()) == 0
        else -> a == b
    }
}
