package dev.nanochat

import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.text.BreakIterator
import java.util.Locale

internal enum class WorkflowInput(val label: String) {
    DOCUMENT("Plik: OCR, PDF lub tekst"), PASTE("Wklejony tekst")
}
internal enum class WorkflowFilter(val label: String) {
    ALL("Cały tekst"), BULLETS("Najważniejsze fragmenty"), TASKS("Wiersze z zadaniami")
}
internal enum class WorkflowOutput(val label: String, val format: ExportFormat?) {
    PREVIEW("Pokaż tekst"), PDF("Zapisz PDF", ExportFormat.PDF), DOCX("Zapisz Word", ExportFormat.DOCX), TXT("Zapisz TXT", ExportFormat.TXT);
    constructor(label: String) : this(label, null)
}
internal object ProReminderDates {
    val format: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm").withResolverStyle(ResolverStyle.STRICT)
    fun parse(input: String, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
        val text = input.trim().lowercase(java.util.Locale.ROOT)
        val relative = Regex("^za ([0-9]{1,4}) (?:min(?:ut[aęy]?)?|godz(?:in[ęay]?)?)$").matchEntire(text)
        val instant = if (relative != null) {
            val value = relative.groupValues[1].toLong()
            if (text.contains(" godz")) now.plusHours(value) else now.plusMinutes(value)
        } else {
            val natural = Regex("^(dziś|dzisiaj|jutro|pojutrze)(?: o)? ([0-9]{1,2})(?::([0-9]{2}))?$").matchEntire(text)
            val date = if (natural != null) {
                val parts = natural.groupValues
                val days = when(parts[1]) { "jutro" -> 1L; "pojutrze" -> 2L; else -> 0L }
                now.toLocalDate().plusDays(days).atTime(parts[2].toInt(), parts[3].ifEmpty { "0" }.toInt())
            } else LocalDateTime.parse(text, format)
            require(now.zone.rules.getValidOffsets(date).size == 1) { "Ta godzina jest niejednoznaczna albo nie istnieje przy zmianie czasu." }
            date.atZone(now.zone)
        }
        require(instant.isAfter(now) && !instant.isAfter(now.plusYears(5))) { "Wybierz przyszły termin, maksymalnie za 5 lat." }
        return instant
    }
}

internal sealed interface ProReminderCommand {
    data class Task(val title: String) : ProReminderCommand
    data class Remind(val whenText: String, val title: String) : ProReminderCommand
    data object NeedDetails : ProReminderCommand

    companion object {
        private val task = Regex("""^(?:/zadanie|dodaj zadanie:)\s+(.+)$""", RegexOption.IGNORE_CASE)
        private val explicit = Regex("""^/przypomnij\s+([^|]{2,40})\s*\|\s*(.+)$""", RegexOption.IGNORE_CASE)
        private val natural = Regex("""^przypomnij mi\s+((?:(?:dziś|dzisiaj|jutro|pojutrze)(?: o)? [0-9]{1,2}(?::[0-9]{2})?|za [0-9]{1,4} (?:min(?:ut[aęy]?)?|godz(?:in[ęay]?)?)))[,;:]?\s+(?:żeby\s+)?(.+)$""", RegexOption.IGNORE_CASE)
        private val start = Regex("""^(?:/przypomnij|przypomnij mi)(?:\s|$)""", RegexOption.IGNORE_CASE)

        fun parse(input: String): ProReminderCommand? {
            val text = input.trim()
            task.matchEntire(text)?.let { return Task(it.groupValues[1].trim()) }
            (explicit.matchEntire(text) ?: natural.matchEntire(text))?.let {
                return Remind(it.groupValues[1].trim(), it.groupValues[2].trim())
            }
            return if (start.containsMatchIn(text)) NeedDetails else null
        }
    }
}

internal object WorkflowText {
    private val locale = Locale.forLanguageTag("pl-PL")
    private val stop = "albo aby oraz jest będą który która które tego tej przez przy tych oraz tylko także jako może żeby lub dla się nie ich tym jak coś pod bez niż jeszcze mieć już".split(" ").toSet()
    private val word = Regex("[\\p{L}]{3,}")
    private val todo = portableWordRegex("^\\s*(?:[-*•]\\s*)?(?:\\[ ]|do zrobienia\\b|zadanie\\b|należy\\b|trzeba\\b|sprawdź\\b|zrób\\b|przygotuj\\b|wyślij\\b|zadzwoń\\b|odbierz\\b|pamiętaj\\b|termin\\s*:)")
    private val title = Regex("(?i)^(?:#{1,6}\\s*)?(?:strona|page|s\\.)\\s+\\d+[\\s:]*$")
    fun filter(input: String, mode: WorkflowFilter): String {
        if (mode == WorkflowFilter.ALL) return input
        val lines = input.lineSequence().map(String::trim).filter(String::isNotBlank).take(1100).toList()
        if (mode == WorkflowFilter.TASKS) return lines.filter(todo::containsMatchIn)
            .take(30).joinToString("\n").ifBlank { "Nie znaleziono wierszy pasujących do wzorców zadań." }
        val candidates = lines.filterNot(title::matches).flatMap { item ->
            val iter = BreakIterator.getSentenceInstance(locale).apply { setText(item) }
            val sentences = mutableListOf<String>()
            var start = iter.first()
            var end = iter.next()
            while (end != BreakIterator.DONE) {
                val s = item.substring(start, end).trim()
                if (s.length >= 15) sentences.add(s.take(450))
                start = end; end = iter.next()
            }
            sentences
        }.distinctBy { it.lowercase(locale) }.take(1000)
        if (candidates.isEmpty()) return lines.filterNot(title::matches).take(8).joinToString("\n") { "- ${it.take(450)}" }
        val tokens = candidates.map { s -> word.findAll(s.lowercase(locale)).map { it.value }.filterNot(stop::contains).toSet() }
        val frequencies = tokens.flatten().groupingBy { it }.eachCount()
        val chosen = candidates.indices.sortedWith(compareByDescending<Int> { i ->
            val words = tokens[i]
            val rank = words.sumOf { term -> (frequencies[term] ?: 1).coerceAtMost(5) - 1 }.toDouble() /
                kotlin.math.sqrt(words.size.coerceAtLeast(1).toDouble())
            rank + (if (candidates[i].any(Char::isDigit)) .3 else .0) + 1.0 / (i + 1)
        }.thenBy { it }).take(8).sorted()
        return chosen.joinToString("\n") { i -> "- ${candidates[i].removePrefix("- ").removePrefix("• ")}" }
    }
}

