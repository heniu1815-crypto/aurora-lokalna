package dev.nanochat

import java.util.Locale
import kotlin.math.min

internal data class VoiceNotePart(val startMillis: Long, val text: String)

internal object ProVoiceNotes {
    private val polish = Locale.forLanguageTag("pl-PL")
    private val sentenceBreak = Regex("(?<=[.!?;])\\s+|\\n+")
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val action = portableWordRegex(
        "(?:^|\\b)(?:trzeba|należy|muszę|musimy|powinienem|powinnam|powinniśmy|" +
            "mam (?:zrobić|wysłać|zadzwonić|kupić|sprawdzić|przygotować|pobrać)|" +
            "przypomnij|pamiętaj|zadanie|zrób|wyślij|zadzwoń|kup|sprawdź|przygotuj|zapisz|zamów|odbierz)(?:\\b|$)"
    )
    private val negation = portableWordRegex(
        "\\b(?:nie\\s+(?:trzeba|należy|muszę|musimy|wysyłaj|dzwoń|kupuj|rób)|nie ma potrzeby)\\b"
    )
    private val common = setOf("się", "oraz", "jest", "było", "będzie", "więc", "tak", "tego", "który", "która", "żeby", "jako", "też", "jeszcze")

    fun clock(millis: Long): String {
        if (millis < 0) return "--:--"
        val sec = millis / 1000
        return String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60)
    }

    private fun sentences(parts: List<VoiceNotePart>): List<VoiceNotePart> = parts.flatMap { part ->
        sentenceBreak.split(part.text.trim()).map { part.copy(text = it.trim()) }.filter { it.text.isNotEmpty() }
    }.distinctBy { it.text.lowercase(polish) }

    fun actions(parts: List<VoiceNotePart>): List<VoiceNotePart> =
        sentences(parts).filter { action.containsMatchIn(it.text) && !negation.containsMatchIn(it.text) }.take(12)

    fun summary(parts: List<VoiceNotePart>): List<VoiceNotePart> {
        val chunks = sentences(parts)
        val tokens = chunks.map { chunk ->
            words.findAll(chunk.text.lowercase(polish)).map { it.value }.filter { it.length >= 3 && it !in common }.toSet()
        }
        val occurrences = tokens.flatten().groupingBy { it }.eachCount()
        return chunks.indices.sortedByDescending { n ->
            val termSet = tokens[n]
            termSet.sumOf { term -> min(4, occurrences[term] ?: 0) }.toDouble() /
                (1 + termSet.size) + (if (n == 0) 0.55 else 0.0) + (if (action.containsMatchIn(chunks[n].text)) 0.2 else 0.0)
        }.take(4).sorted().map(chunks::get)
    }

    fun transcript(parts: List<VoiceNotePart>): String =
        parts.joinToString("\n") { "[${clock(it.startMillis)}] ${it.text.trim()}" }

    fun report(parts: List<VoiceNotePart>): String = buildString {
        appendLine("Notatka z nagrania")
        appendLine()
        appendLine("Najważniejsze fragmenty:")
        summary(parts).forEach { appendLine("• [${clock(it.startMillis)}] ${it.text}") }
        appendLine()
        appendLine("Możliwe zadania do zweryfikowania:")
        val tasks = actions(parts)
        if (tasks.isEmpty()) appendLine("Nie znaleziono wyraźnie sformułowanych zadań.")
        tasks.forEach { appendLine("• [${clock(it.startMillis)}] ${it.text}") }
        appendLine()
        appendLine("Transkrypcja (czasy początku fragmentów):")
        append(transcript(parts))
    }

    fun speechChunks(text: String): List<String> = sentenceBreak.split(text.trim()).filter { it.isNotBlank() }.flatMap { phrase ->
        buildList {
            var rest = phrase.trim()
            while (rest.length > 300) {
                val cut = rest.lastIndexOf(' ', 299).takeIf { it > 0 }
                    ?: if (Character.isHighSurrogate(rest[299])) 299 else 300
                add(rest.take(cut))
                rest = rest.drop(cut).trimStart()
            }
            if (rest.isNotBlank()) add(rest)
        }
    }
}
