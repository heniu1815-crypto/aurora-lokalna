package dev.nanochat

/** Checks only explicitly declared output structure; it does not pretend to verify field facts. */
internal object JsonOutputContract {
    private const val KEY = """[\p{L}_][\p{L}\p{N}_-]{0,40}"""
    private const val KEYS = """($KEY(?:\s*(?:,\s*|\s+i\s+|\s+oraz\s+)$KEY){1,15})"""
    private val declared = portableWordRegex("""\bz kluczami\s+$KEYS(?=\s*[.!?;:\n]|\s*$)""")
    private val separator = Regex("""\s*,\s*|\s+(?:i|oraz)\s+""", RegexOption.IGNORE_CASE)
    private val perField = portableWordRegex(
        """\b($KEY)\s+(?:to|ma być)\s+obiekt(?:em)?\s+z\s+(?:tymi\s+(?:samymi\s+)?(?:\p{L}+\s+)?kluczami|kluczem dla każdego pola)\b""",
    )
    private val labels = portableWordRegex("""\boznaczeniami\s+([A-Z][A-Z0-9]{0,7})\s+(?:albo|lub)\s+([A-Z][A-Z0-9]{0,7})\b""")

    fun issue(request: String, value: JsonValue): String? {
        if (request.length > 6500) return null
        val keys = declared.findAll(request).take(2).toList().singleOrNull()
            ?.groupValues?.get(1)?.split(separator)?.takeIf { it.toSet().size == it.size } ?: return null
        val fields = (value as? JsonValue.Obj)?.fields
        if (fields?.keys != keys.toSet()) return "Zwróć dokładnie klucze JSON: ${keys.joinToString() }."
        val grouping = perField.findAll(request).take(2).toList().singleOrNull() ?: return null
        val container = grouping.groupValues[1].takeIf { it in keys } ?: return null
        val expected = keys.filter { it != container }.toSet()
        val actual = (fields[container] as? JsonValue.Obj)?.fields
        if (actual?.keys != expected)
            return "W obiekcie „$container” podaj źródło osobno dla każdego pola: ${expected.joinToString()}; nazw źródeł nie używaj jako kluczy."
        val sourceLabels = labels.find(request, grouping.range.last + 1)?.groupValues?.drop(1)?.toSet() ?: return null
        if (actual.values.any { it !is JsonValue.Str || it.value !in sourceLabels })
            return "W obiekcie „$container” wartości mają być oznaczeniami: ${sourceLabels.joinToString(" lub ")}."
        return null
    }
}
