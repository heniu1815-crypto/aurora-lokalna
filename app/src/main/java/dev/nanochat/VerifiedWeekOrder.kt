package dev.nanochat

/** Small finite constraint solver. Unsupported or ambiguous wording opts out, not guesses. */
internal object VerifiedWeekOrder {
    private val regular = RegexOption.IGNORE_CASE
    private const val NAME = """([\p{L}][\p{L}-]{0,28})"""
    private val people = Regex("""^(?:Pięć|5)\s+osób\s*:\s*(.+)$""", regular)
    private val compactPremise = Regex("""^(?:Pięć|5) osób przypisz pojedynczo od poniedziałku do piątku$""", regular)
    private val compactFormat = Regex("""^Zwróć (?:wyłącznie|tylko) imiona po kolei, rozdzielone średnikami, bez spacji$""", regular)
    private val premise = Regex("""^Każda ma jeden inny termin w kolejności poniedziałek\s*[–—-]\s*piątek$""", regular)
    private val after = Regex("""^$NAME jest (bezpośrednio )?(po|przed) $NAME$""", regular)
    private val distance = Regex("""^$NAME jest dokładnie (jeden|dwa|trzy|cztery|[1-4]) (?:dzień|dni) (po|przed) $NAME$""", regular)
    private val day = Regex("""^$NAME (nie )?jest w (poniedziałek|wtorek|środę|czwartek|piątek)$""", regular)
    private val instructions = listOf(
        "Podaj kolejność od poniedziałku do piątku",
        "Sprawdź każdy warunek i wskaż, dlaczego rozwiązanie jest jedyne albo podaj drugi poprawny wariant, jeśli nie jest",
    )
    private val days = listOf("poniedziałek", "wtorek", "środa", "czwartek", "piątek")
    private val accusatives = days.toMutableList().apply { set(2, "środę") }

    fun answer(input: String): String? {
        if (input.length !in 100..1800) return null
        val clauses = input.split(Regex("""[.!?](?=\s+|$)|\n""")).map(String::trim).filter(String::isNotBlank)
        val compact = clauses.count(compactPremise::matches) == 1 && clauses.count(compactFormat::matches) == 1
        val declared = clauses.mapNotNull { people.matchEntire(it) }.singleOrNull()
        fun forms(name: String): Set<String> {
            val base = name.lowercase()
            return if (base.endsWith("a")) {
                val stem = base.dropLast(1)
                setOf(base, stem + "ą", stem + "y", stem + "i", stem + "ę")
            } else setOf(base, base + "em", base + "ie", base + "u", base + "a")
        }
        val names = if (compact && declared == null) {
            val subjects = clauses.mapNotNull { (distance.matchEntire(it) ?: after.matchEntire(it) ?: day.matchEntire(it))?.groupValues?.get(1) }
                .distinctBy(String::lowercase)
            val unresolved = clauses.mapNotNull { (distance.matchEntire(it) ?: after.matchEntire(it))?.groupValues?.get(4) }
                .filter { ref -> subjects.none { ref.lowercase() in forms(it) } }.distinctBy(String::lowercase)
            if (subjects.size == 5 && unresolved.isEmpty()) subjects
            else if (subjects.size == 4 && unresolved.isNotEmpty()) {
                // Both locative and instrumental must reduce to the same single stem.
                // E.g. Stefan → po Stefanie, przed Stefanem. No guessing other stems.
                val stems = unresolved.map { form ->
                    if (!Regex("""[\p{Lu}][\p{Ll}]{1,24}n(?:ie|em)""").matches(form)) return null
                    form.dropLast(2)
                }.distinctBy(String::lowercase)
                subjects + (stems.singleOrNull() ?: return null)
            } else return null
        } else {
            if (compact || declared == null || clauses.count(premise::matches) != 1 ||
                instructions.none { rule -> clauses.any { it.equals(rule, true) } }) return null
            declared.groupValues[1].split(Regex("""\s*,\s*|\s+i\s+""", regular))
        }
        if (names.size != 5 || names.map(String::lowercase).toSet().size != 5 ||
            names.any { !Regex(NAME).matches(it) }) return null
        fun resolve(form: String): Int? {
            val value = form.lowercase()
            return names.indices.filter { value in forms(names[it]) }.singleOrNull()
        }
        val rules = mutableListOf<Pair<String, (IntArray) -> Boolean>>()
        for (c in clauses) {
            if (c == declared?.value || premise.matches(c) || (compact && (compactPremise.matches(c) || compactFormat.matches(c))) || instructions.any { c.equals(it, true) } ||
                c.equals("Łamigłówka bez internetu", true) || c.equals("Bez internetu", true)) continue
            val relative = after.matchEntire(c)
            val exact = distance.matchEntire(c)
            val weekday = day.matchEntire(c)
            val predicate: (IntArray) -> Boolean
            when {
                relative != null || exact != null -> {
                    val m = relative ?: exact ?: return null
                    val a = resolve(m.groupValues[1]) ?: return null
                    val b = resolve(m.groupValues[4]) ?: return null
                    if (a == b) return null
                    val sign = if (m.groupValues[3].equals("po", true)) 1 else -1
                    val count = if (exact != null) when (m.groupValues[2].lowercase()) {
                        "jeden", "1" -> 1; "dwa", "2" -> 2; "trzy", "3" -> 3; "cztery", "4" -> 4
                        else -> return null
                    } else if (m.groupValues[2].isNotEmpty()) 1 else null
                    predicate = { positions ->
                        val gap = (positions[a] - positions[b]) * sign
                        if (count != null) gap == count else gap > 0
                    }
                }
                weekday != null -> {
                    val person = resolve(weekday.groupValues[1]) ?: return null
                    val d = accusatives.indexOf(weekday.groupValues[3].lowercase())
                    val negative = weekday.groupValues[2].isNotEmpty()
                    predicate = { positions -> (positions[person] == d) != negative }
                }
                else -> return null
            }
            rules += c to predicate
        }
        if (rules.isEmpty() || rules.size > 12) return null
        val solutions = mutableListOf<IntArray>()
        val pos = IntArray(5)
        fun walk(i: Int, used: Int) {
            if (i == 5) {
                if (rules.all { (_, check) -> check(pos) }) solutions += pos.copyOf()
                return
            }
            for (day in 0..4) if (used and (1 shl day) == 0) {
                pos[i] = day
                walk(i + 1, used or (1 shl day))
            }
        }
        walk(0, 0)
        fun show(positions: IntArray) = days.indices.joinToString(", ") { day ->
            "${days[day]}: ${names[positions.indexOf(day)]}"
        }
        if (compact) return when (solutions.size) {
            0 -> "Brak rozwiązania zgodnego ze wszystkimi warunkami."
            1 -> days.indices.joinToString(";") { names[solutions.single().indexOf(it)] }
            else -> "Warunki nie wyznaczają jednej kolejności (wariantów: ${solutions.size})."
        }
        return buildString {
            if (solutions.isEmpty()) append("Nie ma rozwiązania zgodnego ze wszystkimi warunkami.")
            else {
                appendLine("Kolejność: ${show(solutions[0])}.")
                solutions.getOrNull(1)?.let { appendLine("Drugi wariant: ${show(it)}.") }
                if (instructions.drop(1).any { rule -> clauses.any { it.equals(rule, true) } }) {
                    appendLine("Warunki spełnione w podanych wariantach:")
                    rules.forEach { (description, _) -> appendLine("• $description.") }
                }
            }
            append("Sprawdziłam wszystkie 120 kolejności; warunki spełnia ${solutions.size}.")
        }
    }
}
