package dev.nanochat

import java.math.BigDecimal
import java.util.Locale

/**
 * A narrow, exact local recipe for a report about quantity × unit price + fixed fee.
 * Unsupported wording is not guessed: the caller falls back to the general planner.
 */
internal object MissionBudget {
    private const val MONEY = "[0-9]{1,6}(?:[.,][0-9]{1,2})?"
    private val words = mapOf(
        "jeden" to 1, "jednego" to 1, "jedna" to 1, "jednej" to 1,
        "dwa" to 2, "dwóch" to 2, "dwoch" to 2, "dwie" to 2,
        "trzy" to 3, "trzech" to 3, "cztery" to 4, "czterech" to 4,
        "pięć" to 5, "pięciu" to 5, "sześć" to 6, "sześciu" to 6,
        "siedem" to 7, "siedmiu" to 7, "osiem" to 8, "ośmiu" to 8,
        "dziewięć" to 9, "dziewięciu" to 9, "dziesięć" to 10, "dziesięciu" to 10,
    )
    private val count = "(?:[1-9][0-9]{0,2}|" + words.keys.joinToString("|") + ")"
    private val phrase = Regex(
        """(?:policz|oblicz)(?: dla)? ($count) \p{L}{2,32} po ($MONEY) zł (?:i|oraz) (?:jednej |jedną )?opłat(?:y|ę|a) ($MONEY) zł (?:łączny koszt|sumę|razem) (?:i|oraz) (?:resztę|różnicę) (?:z|ze) ($MONEY) zł""",
        RegexOption.IGNORE_CASE,
    )
    private val expression = Regex(
        """(?:policz|oblicz) ($count) *(?:×|\*) *($MONEY) zł *\+ *($MONEY) zł""", RegexOption.IGNORE_CASE,
    )
    private val draftWithBudget = Regex(
        """napisz (dwa krótkie wnioski|krótki wniosek) (?:o tym wyniku|z tego wyniku), zakładając budżet ($MONEY) zł""",
        RegexOption.IGNORE_CASE,
    )
    private val draft = Regex("""napisz (dwa krótkie wnioski|krótki wniosek) z tymi dwiema liczbami""", RegexOption.IGNORE_CASE)
    private val export = Regex(
        """(?:(?:z tych danych )?przygotuj|zapisz(?: podsumowanie)? jako) (?:nowy )?(pdf|txt|docx|html|markdown|md) (?:„([^”]{1,70})”|"([^"]{1,70})")(?: i pokaż kartę pliku)?""",
        RegexOption.IGNORE_CASE,
    )
    private val status = Regex(
        """(?:podaj tylko faktycznie ukończone kroki|(?:w podsumowaniu )?wskaż, które kroki naprawdę wykonano i czy jest gotowy PDF)""",
        RegexOption.IGNORE_CASE,
    )
    private val guard = Regex(
        """(?:bez internetu|nie zmieniaj istniejących plików|nie nadpisuj istniejących plików|nic nie wysyłaj(?: i nie zmieniaj istniejących plików)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val intro = Regex(
        """(?:(?:wykonaj lokalnie|na potrzeby|na potrzeby testu) (?:test )?[\p{L}0-9 _-]{0,100}?bez internetu\s*:\s*)""",
        RegexOption.IGNORE_CASE,
    )
    private val index = Regex("""\(([1-4])\)\s+""")

    data class Report(
        val count: Int,
        val unit: BigDecimal,
        val fee: BigDecimal,
        val budget: BigDecimal,
        val title: String,
        val format: String,
        val splitConclusions: Boolean,
    ) {
        val total: BigDecimal get() = unit.multiply(BigDecimal.valueOf(count.toLong())).add(fee)
        private val balance: BigDecimal get() = budget.subtract(total)
        private val totalExpression get() = "$count * ${number(unit)} + ${number(fee)}"
        private val balanceExpression get() = "${number(budget)} - ($totalExpression)"
        fun plan() = listOf(
            MissionStep(MissionAction.CALC, "Policz łączny koszt", totalExpression),
            MissionStep(MissionAction.CALC, "Policz resztę z budżetu", balanceExpression),
            MissionStep(MissionAction.DRAFT, "Napisz wniosek z obliczeń", "Podsumuj obliczenia kosztu i dostępnego budżetu."),
            MissionStep(MissionAction.EXPORT, "Zapisz podsumowanie w pliku", format),
        )

        fun summary(mission: Mission, at: Int): String? {
            // An edited/external plan cannot use this shortcut to skip arbitrary instructions.
            if (at != 2 || mission.steps.map { it.action to it.input } != plan().map { it.action to it.input }) return null
            val results = mission.steps.take(at)
            check(results.all { it.status == MissionStatus.DONE }) {
                "Brakuje ukończonego obliczenia kosztu lub reszty. Nie utworzono podsumowania."
            }
            val checked = results.zip(listOf(total, balance)).all { (step, want) ->
                val fromReceipt = step.result.takeIf { it.startsWith(step.input + " = ") }
                    ?.substringAfter(" = ")?.replace(",", ".")?.toBigDecimalOrNull()
                fromReceipt?.compareTo(want) == 0
            }
            check(checked) { "Wynik obliczenia nie zgadza się z danymi zadania. Nie utworzono podsumowania." }
            val main = "Łączny koszt to ${currency(total)}."
            val rest = when (balance.signum()) {
                -1 -> "Brakuje ${currency(balance.abs())} do budżetu ${currency(budget)}."
                0 -> "Koszt dokładnie mieści się w budżecie ${currency(budget)}."
                else -> "Z budżetu ${currency(budget)} zostaje ${currency(balance)}."
            }
            return "# $title\n\n" + if (splitConclusions) "- $main\n- $rest" else "$main $rest"
        }
    }

    private fun number(value: BigDecimal) = value.stripTrailingZeros().toPlainString()
    private fun currency(value: BigDecimal) = number(value).replace('.', ',') + " zł"
    private fun numeric(value: String) = value.replace(',', '.').toBigDecimal()
    private fun quantity(value: String) = value.toIntOrNull() ?: words.getValue(value.lowercase(Locale.ROOT))

    fun parse(goal: String): Report? {
        val text = goal.trim().replace(Regex("""[\s\p{Zs}]+"""), " ").replaceFirst(intro, "")
        val numbered = index.findAll(text).map { it.groupValues[1].toInt() }.toList()
        if (numbered.isNotEmpty() && numbered != (1..numbered.size).toList()) return null
        val normalized = text.replace(Regex("""(?:^|;\s*)\([1-4]\)\s+""")) {
            if (it.range.first == 0) "" else "; "
        }
        // Split after the closing requested title, not around decimal amounts or inside titles.
        val clauses = normalized.replace(Regex("""([”"])\.(\s+)"""), "$1;$2")
            .split(';').flatMap { it.trim().split(Regex("""\.\s+(?=(?:Nic|Nie|Bez)\b)""", RegexOption.IGNORE_CASE)) }
            .map { it.trim().trimEnd('.', '!') }.filter { it.isNotBlank() && !guard.matches(it) }
        if (clauses.size !in 3..4 || clauses.size == 4 && !status.matches(clauses[3])) return null
        if (numbered.isNotEmpty() && numbered.size != clauses.size) return null
        val direct = phrase.matchEntire(clauses[0])
        val interpreted = if (direct == null) expression.matchEntire(clauses[0]) ?: return null else null
        val first = direct ?: interpreted ?: return null
        val draftInfo = if (direct != null) draft.matchEntire(clauses[1]) else draftWithBudget.matchEntire(clauses[1])
        if (draftInfo == null) return null
        val output = export.matchEntire(clauses[2]) ?: return null
        val title = output.groupValues[2].ifBlank { output.groupValues[3] }.trim()
        if (title.isBlank() || title.any { it.isISOControl() }) return null
        val format = output.groupValues[1].lowercase(Locale.ROOT).let { if (it == "markdown") "md" else it }
        return Report(
            quantity(first.groupValues[1]), numeric(first.groupValues[2]), numeric(first.groupValues[3]),
            numeric(direct?.groupValues?.get(4) ?: draftInfo.groupValues[2]), title, format,
            draftInfo.groupValues[1].startsWith("dwa", ignoreCase = true),
        )
    }
}
