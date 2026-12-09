package dev.nanochat

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Read-only projection. Does not read the network, call a model or promote result prose to evidence. */
internal object EvidenceDossier {
    private const val WEB_LIMIT = 12
    private const val READ_LIMIT = 8
    private const val INDEX_LIMIT = 8
    private const val LINE_LIMIT = 280
    private const val READ_NOTE = "\n[Odczyt skrócono do limitu zadania.]"
    private val terminal = setOf(MissionStatus.DONE, MissionStatus.PARTIAL_DONE)
    private val safeName = Regex("""[^/\\\p{Cntrl}]{1,93}\.(?i:md|txt|csv)""")

    enum class Kind(val plural: String) {
        WEB("Zapisane cytaty z odczytanych stron"),
        MISSION_FILE("Zapisane fragmenty plików z wykonanych kroków"),
        PROJECT_INDEX("Znalezione ręcznie w bieżącym indeksie projektu"),
    }

    data class Entry(
        val kind: Kind,
        val reference: String,
        val source: String,
        val location: String,
        val excerpt: String,
        val cautions: List<String> = emptyList(),
        val url: String? = null,
    )

    data class Snapshot(
        val goal: String?,
        val entries: List<Entry>,
        val omitted: Int,
        val unrecordedWebSteps: Int,
        val indexedQuery: String?,
    )

    fun build(mission: Mission?, indexed: List<ProCitation> = emptyList(), indexQuery: String? = null): Snapshot {
        val steps = mission?.steps.orEmpty().take(MissionPlan.LIMIT)
        val web = LinkedHashMap<Pair<String, String>, Pair<Entry, MutableList<Int>>>()
        var noLedger = 0
        steps.forEachIndexed { index, step ->
            if (!step.action.network || step.status !in terminal) return@forEachIndexed
            if (step.evidence.isEmpty()) noLedger++
            step.evidence.take(MissionEvidence.SOURCES_PER_STEP).forEach { source ->
                MissionEvidence.quotes(listOf(source)).forEach { quote ->
                    val key = source.url to quote.excerpt
                    val found = web[key]
                    val cautions = listOfNotNull(
                        if (source.clipped) "Odczyt strony mógł nie objąć całej treści." else null,
                        if (step.status == MissionStatus.PARTIAL_DONE) "Wynik tego kroku jest częściowy." else null
                    )
                    if (found != null) {
                        if (index + 1 !in found.second) found.second += index + 1
                        if (!found.first.cautions.containsAll(cautions))
                            web[key] = found.first.copy(cautions = (found.first.cautions + cautions).distinct()) to found.second
                    } else {
                        web[key] = Entry(Kind.WEB, quote.id, source.title, "", quote.excerpt, cautions, source.url) to mutableListOf(index + 1)
                    }
                }
            }
        }
        val webEntries = web.values.map { (item, stepsAt) ->
            item.copy(location = if (stepsAt.size == 1) "Krok ${stepsAt.single()}" else "Kroki ${stepsAt.joinToString()}")
        }
        val fileEntries = steps.flatMapIndexed { index, step -> missionRead(step, index + 1) }
        val indexEntries = indexed.asSequence().take(24)
            .filter { it.file.isNotBlank() && it.file.length <= 640 && it.line >= 1 && (it.page == null || it.page >= 1) &&
                it.quote.isNotBlank() && it.quote.length <= 230 }
            .distinctBy { listOf(it.file, it.page, it.line, it.quote) }
            .mapIndexed { i, quote ->
                val location = (quote.page?.let { "s. $it, " }.orEmpty()) + "wiersz ${quote.line}"
                val note = if (quote.ocr == true) listOf("Tekst z OCR; porównaj z oryginałem.") else emptyList()
                Entry(Kind.PROJECT_INDEX, "L${i + 1}", quote.file, location, quote.quote, note)
            }.toList()
        val selected = webEntries.take(WEB_LIMIT) + fileEntries.take(READ_LIMIT) + indexEntries.take(INDEX_LIMIT)
        return Snapshot(mission?.goal, selected, webEntries.size + fileEntries.size + indexEntries.size - selected.size,
            noLedger, indexQuery?.take(EvidenceAnswer.MAX_QUESTION))
    }

    /**
     * READ is a deterministic engine step; use its filename-bound result prefix, never DRAFT/DIFF prose.
     * Text is the stored checkpoint excerpt, not a claim about the current file on disk.
     */
    private fun missionRead(step: MissionStep, at: Int): List<Entry> {
        if (step.action != MissionAction.READ || step.status !in terminal ||
            !safeName.matches(step.input) || step.input.any { it.isISOControl() }) return emptyList()
        val prefix = "Plik: ${step.input}\n"
        if (!step.result.startsWith(prefix)) return emptyList()
        val content = step.result.removePrefix(prefix)
        val partial = step.status == MissionStatus.PARTIAL_DONE
        val body = if (partial) content.removeSuffix(READ_NOTE) else content
        return body.lineSequence().take(80).withIndex().filter { it.value.isNotBlank() }.take(2)
            .map { (index, line) ->
                val clipping = line.length > LINE_LIMIT
                val excerpt = line.take(LINE_LIMIT).dropLastWhile(Char::isHighSurrogate)
                Entry(
                    Kind.MISSION_FILE, "P$at-${index + 1}", step.input, "Krok $at, wiersz ${index + 1} odczytu",
                    excerpt,
                    listOfNotNull("Zapis z chwili kroku; nie sprawdzano obecnej wersji pliku.",
                        if (partial || clipping) "Przytoczono fragment niepełnego odczytu." else null)
                )
            }.toList()
    }

    /** The TXT never embeds remote media, interprets quoted text as commands or contains an invented URI. */
    fun report(snapshot: Snapshot, projectName: String, savedAtMillis: Long? = null): String = buildString {
        appendLine("TECZKA ŹRÓDEŁ")
        appendLine("Projekt: " + literal(projectName.take(100)))
        snapshot.goal?.let { appendLine("Zadanie: " + literal(it.take(MissionPlan.GOAL))) }
        savedAtMillis?.takeIf { it > 0 }?.let {
            appendLine("Ostatni zapis zadania: " + date(it) + " (nie czas odczytu źródła)")
        }
        snapshot.indexedQuery?.let {
            appendLine("Dodatkowe pytanie do indeksu: " + literal(it))
            appendLine("Cytaty L dodano z bieżącego indeksu; nie oznacza to, że zadanie ich użyło.")
        }
        appendLine()
        appendLine("Raport lokalny. Nie otwarto ponownie stron ani plików kroku, nie sprawdzano aktualności informacji.")
        if (snapshot.unrecordedWebSteps > 0)
            appendLine("Kroki sieciowe bez zapisanego rejestru cytatów: ${snapshot.unrecordedWebSteps}. Nie użyto ich opisów zamiast dowodów.")
        if (snapshot.omitted > 0) appendLine("Pominięte cytaty ze względu na limit podglądu: ${snapshot.omitted}.")
        Kind.entries.forEach { kind ->
            val list = snapshot.entries.filter { it.kind == kind }
            if (list.isEmpty()) return@forEach
            appendLine()
            appendLine(kind.plural)
            list.forEach { item ->
                appendLine()
                appendLine("[${item.reference}] " + literal(item.source))
                appendLine(literal(item.location))
                item.url?.let { appendLine("Zapisany adres: " + literal(it)) }
                item.cautions.forEach { appendLine(it) }
                appendLine("„" + literal(item.excerpt) + "”")
            }
        }
        if (snapshot.entries.isEmpty()) appendLine("Brak zapisanych fragmentów do przedstawienia.")
    }.trimEnd()

    /** Surface formatting controls instead of letting material impersonate a source label. */
    fun literal(text: String): String = buildString(text.length) {
        for (c in text) {
            if (c.isISOControl() || c in '\u2028'..'\u202e' || c in '\u2066'..'\u2069' || c == '\u061c' ||
                c == '\u200e' || c == '\u200f') {
                append("[U+").append(c.code.toString(16).uppercase().padStart(4, '0')).append(']')
            } else append(c)
        }
    }

    fun date(millis: Long): String = runCatching {
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    }.getOrDefault("nieznany")
}
