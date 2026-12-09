package dev.nanochat

import java.text.Normalizer
import java.util.Locale

/** Checks explicit, mechanically verifiable output requirements, not inferred facts. */
internal class RequiredDocumentContent private constructor(
    private val lastSentence: String?,
    private val facts: List<Pair<String, String>>,
    private val labeledFacts: Map<String, Pair<String, String>>,
    val hasConflictingInput: Boolean,
) {
    val hasLabeledFacts: Boolean get() = labeledFacts.isNotEmpty()
    val hasRequirements: Boolean get() = lastSentence != null || facts.isNotEmpty() || hasLabeledFacts || hasConflictingInput

    fun issues(body: String): List<String> = if (!hasRequirements) emptyList() else buildList {
        val normalized = canonical(body)
        if (hasConflictingInput) add("sprzeczne wartości pod tą samą nazwą w poleceniu")
        if (lastSentence != null) {
            val tail = normalized.trimEnd(' ', '.', '!', '?', '"', '”', '»')
                .split(Regex("""(?:[.!?][ \t]+|\n+)""")).lastOrNull().orEmpty().trim()
            if (tail.trim('"', '„', '“', '«') != lastSentence) add("brakuje wskazanego ostatniego zdania")
        }
        val accepted = factsIn(normalized).toSet()
        val missing = facts.count { it !in accepted }
        if (missing > 0) add("brakuje $missing z podanych wartości lub ich jednostek")
        if (hasLabeledFacts) {
            val rows = normalized.lineSequence().mapNotNull { line ->
                field.find(line)?.let { it.groupValues[1].trim() to it.groupValues[2] }
            }.groupBy({ it.first }, { it.second })
            val mismatch = labeledFacts.count { (label, fact) ->
                val found = rows[label]?.singleOrNull()
                found == null || exactFact(found) != fact
            }
            if (mismatch > 0) add("brakuje poprawnego, jednoznacznego przypisania $mismatch z wymaganych wartości do nazw")
        }
    }

    companion object {
        private val data = Regex("""(?:^|[\s.;])(?:dane liczbowe|wartosci do zachowania|wymagane wartosci|required values|numeric facts)[ \t]*:[ \t]*([^\r\n]{1,260}?)(?=(?:[.!?](?:\s|$))|$)""")
        private val ending = Regex("""(?:^|[\s.;])(?:ostatnie zdanie|zakoncz zdaniem|final sentence|last sentence)[ \t]*:[ \t]*([^\r\n]{1,220}?)(?=(?:[.!?](?:[”"]?(?:\s|$)))|$)""")
        private val units = Regex("""(?<![\p{L}\d.,+-])(-?\d{1,12}(?:[.,]\d{1,6})?)[ \t]*(zl|pln|osobom|osob|osoby|osoba|osobe|sztuk|sztuki|sztuka|sztuke|kg|godzin|godziny|godzina|godzine|%|procent|percent|people|persons?|items?|hours?|january|february|march|april|may|june|july|august|september|october|november|december|stycznia|lutego|marca|kwietnia|maja|czerwca|lipca|sierpnia|wrzesnia|pazdziernika|listopada|grudnia)(?!\p{L})""")
        private val field = Regex("""^[ \t]*(?:[-*•][ \t]+)?([\p{L}][\p{L}0-9 /()-]{1,63}):[ \t]*(.{1,120})$""")
        private val fieldHeader = Regex("""^[ \t]*(?:#{1,6}[ \t]+)?(?:wymagane dane|required facts):[ \t]*$""")
        private fun exactFact(value: String): Pair<String, String>? {
            val trimmed = value.trim().trimEnd('.', ';').trim()
            return if (units.matches(trimmed)) factsIn(trimmed).singleOrNull() else null
        }
        private fun labeledFactsIn(text: String): Map<String, List<Pair<String, String>>> {
            val lines = text.lines()
            val start = lines.indexOfFirst { fieldHeader.matches(it) }
            if (start < 0) return emptyMap()
            val pairs = lines.drop(start + 1).takeWhile { field.matches(it) }.mapNotNull { line ->
                val match = field.matchEntire(line) ?: return@mapNotNull null
                val fact = exactFact(match.groupValues[2]) ?: return@mapNotNull null
                match.groupValues[1].trim() to fact
            }
            // Ambiguous labels are not interpreted as instructions to silently choose one value.
            return pairs.groupBy({ it.first }, { it.second }).mapValues { (_, values) -> values.distinct() }
        }
        private val marks = Regex("""\p{M}+""")
        private val spaces = Regex("""[ \t\u00a0\u202f]+""")

        fun parse(brief: String): RequiredDocumentContent {
            val plainBrief = canonical(brief.take(6000))
            val requestedEnd = ending.find(plainBrief)?.groupValues?.get(1)
                ?.trim(' ', '"', '„', '“', '”', '«', '»')
                ?.takeIf { it.any(Char::isLetter) }
            val requestedFacts = data.find(plainBrief)?.groupValues?.get(1)
                ?.let(::factsIn)?.distinct()?.take(12).orEmpty()
            val labeled = labeledFactsIn(plainBrief)
            return RequiredDocumentContent(requestedEnd, requestedFacts,
                labeled.mapNotNull { (label, values) -> values.singleOrNull()?.let { label to it } }.toMap(),
                labeled.values.any { it.size > 1 })
        }

        private fun factsIn(text: String): List<Pair<String, String>> = units.findAll(text).mapNotNull { m ->
            val v = m.groupValues[1].replace(',', '.').toBigDecimalOrNull()
                ?.stripTrailingZeros()?.toPlainString() ?: return@mapNotNull null
            val unit = when (val raw = m.groupValues[2]) {
                "zl", "pln" -> "pln"
                "procent", "percent", "%" -> "%"
                "people", "person", "persons" -> "osoby"
                "item", "items" -> "sztuki"
                "hour", "hours" -> "godziny"
                else -> when {
                    raw.startsWith("osob") -> "osoby"
                    raw.startsWith("sztuk") -> "sztuki"
                    raw.startsWith("godzin") -> "godziny"
                    else -> raw
                }
            }
            v to unit
        }.toList()

        private fun canonical(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFKD)
            .replace(marks, "")
            .replace("**", "")
            .replace(spaces, " ")
    }
}
