package dev.nanochat

/** Explicit 24-hour clock arithmetic. Never infer a timezone, date or missing operation. */
internal object VerifiedClock {
    private val header = Regex("""^(?:Jest|Godzina początkowa to) ([01]\d|2[0-3]):([0-5]\d)$""", RegexOption.IGNORE_CASE)
    private val op = Regex("""^(?:od wyniku )?(dodaj|odejmij) (\d{1,5}) (minutę|minuty|minut|min)$""", RegexOption.IGNORE_CASE)
    private val format = Regex("""^(?:Zwróć|Podaj) (?:tylko )?godzinę w formacie (?:GG|HH):MM(?: bez żadnego komentarza)?$""", RegexOption.IGNORE_CASE)
    private val convention = "Zegar jest w formacie 24-godzinnym"

    fun answer(input: String): String? {
        if (input.length !in 24..900) return null
        val parts = input.split(Regex("""[.!?](?=\s+|$)|[\n,]""")).map(String::trim).filter(String::isNotEmpty)
        val start = header.matchEntire(parts.firstOrNull() ?: return null) ?: return null
        if (!format.matches(parts.last()) || parts.size < 3) return null
        var total = start.groupValues[1].toInt() * 60 + start.groupValues[2].toInt()
        var steps = 0
        var hasConvention = false
        for (part in parts.drop(1).dropLast(1)) {
            if (part.equals(convention, true) && steps == 0 && !hasConvention) { hasConvention = true; continue }
            val change = op.matchEntire(part) ?: return null
            val minutes = change.groupValues[2].toInt()
            total += if (change.groupValues[1].equals("dodaj", true)) minutes else -minutes
            if (++steps > 8) return null
        }
        if (steps == 0) return null
        val wrapped = Math.floorMod(total, 24 * 60)
        return "${(wrapped / 60).toString().padStart(2, '0')}:${(wrapped % 60).toString().padStart(2, '0')}"
    }
}
