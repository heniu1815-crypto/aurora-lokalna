package dev.nanochat


enum class AuroraRunMode(val label: String, val budget: Int) {
    QUICK("Szybko", 640),
    DETAILED("Dokładnie", 1536)
}

// Small, consciously restricted grammar. No guesses for dates/currency/operator precedence;
// ambiguous prose still goes to AICore, and explicit slash commands always win.
object ProNativeRoute {
    private val math = Regex("""(?iu)^(?:oblicz|policz|ile to(?: jest)?)\s+([+-]?\d{1,12}(?:[.,]\d{1,8})?)\s*([+\-*/×÷])\s*([+-]?\d{1,12}(?:[.,]\d{1,8})?)\s*[?=.]?\s*$""")
    private val time = Regex("""(?iu)^(?:ile to(?: jest)?\s+)?(\d{1,10})\s*(?:min\.?|minut)\s+(?:na|w)\s+godzin(?:y|ach)?\s*[?]?\s*$""")

    fun answer(input: String): String? {
        val t = input.trim()
        time.matchEntire(t)?.let {
            val minutes = it.groupValues[1].toLong()
            return "$minutes min = ${minutes / 60} godz. ${minutes % 60} min."
        }
        val exp = math.matchEntire(t)?.groupValues ?: return null
        val a = exp[1].replace(',', '.').toBigDecimal()
        val b = exp[3].replace(',', '.').toBigDecimal()
        val r = when (exp[2]) {
            "+" -> a + b
            "-" -> a - b
            "*", "×" -> a * b
            else -> if (b.signum() != 0) a.divide(b, 10, java.math.RoundingMode.HALF_UP)
                else return "Nie można dzielić przez zero."
        }
        val rounded = exp[2] in listOf("/", "÷") && (r * b).compareTo(a) != 0
        return (if (rounded) "≈ " else "") + r.stripTrailingZeros().toPlainString().replace('.', ',')
    }
}
