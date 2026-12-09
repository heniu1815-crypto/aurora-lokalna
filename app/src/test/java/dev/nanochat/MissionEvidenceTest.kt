package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MissionEvidenceTest {
    private val first = ReaderArticle("https://example.org/um870", "Dane produktu",
        listOf("UM870 Slim ma procesor AMD Ryzen 7 8745H oraz 32 GB RAM w badanej konfiguracji.",
            "Producent nie potwierdził wyniku pomiarów temperatury procesora."), false)
    private val second = ReaderArticle("https://example.net/another", "Inne urządzenie",
        listOf("Drugi komputer w bazie ma Ryzen 7 8845HS oraz 64 GB pamięci operacyjnej."), true)
    private val sources = MissionEvidence.collect(listOf(ReaderMatch(first, first.paragraphs), ReaderMatch(second, second.paragraphs)))
    private val quotes = MissionEvidence.quotes(sources)

    @Test fun onlyOriginalPageExcerptsAcquireIds() {
        val poisoned = MissionEvidence.collect(listOf(
            ReaderMatch(first, listOf("Ten fikcyjny fragment pochodzi z wyników dostawcy, nie oryginału."))))
        val content = poisoned.single().excerpts
        assertTrue(content.isNotEmpty())
        assertTrue(content.all { first.text.contains(it) })
        assertFalse(content.joinToString().contains("fikcyjny"))
    }

    @Test fun citationIdsSurviveOrderAndCodec() {
        val decoded = MissionEvidence.decode(MissionEvidence.encode(sources.reversed()))
        assertEquals(sources.reversed(), decoded)
        assertEquals(quotes.map { it.id }.toSet(), MissionEvidence.quotes(decoded).map { it.id }.toSet())
        assertEquals(emptyList<MissionEvidence.Source>(), MissionEvidence.decode(null))
    }

    @Test fun reportAndTableContainOnlyOriginalQuotesAndAppMetadata() {
        val a = quotes.first()
        val report = MissionEvidence.report(quotes, "Dwie dostępne strony.")
        assertTrue(report.contains("[${a.id}]"))
        assertTrue(report.contains(first.url))
        assertTrue(report.contains(second.paragraphs.single()))
        assertTrue(report.contains("Aurora nie streszcza ich ani nie potwierdza twierdzeń"))
        assertFalse(report.contains("Opracowanie modelu"))
        val table = OfficeFiles.rows(MissionEvidence.table(quotes, "Dwie dostępne strony."), false)
        assertEquals(6, table.first().size)
        assertEquals("Rodzaj", table.first().first())
        assertEquals("Cytat ze strony", table[1].first())
        assertEquals(first.url, table[1][4])
        assertEquals(a.excerpt, table[1][2])
        assertEquals(quotes.map { it.excerpt }, table.drop(1).map { it[2] })
    }

    @Test fun wordingAndNumbersCannotReverseAPolarityInReportOrTable() {
        val exact = "Operator nie gwarantuje 8 godzin działania; «8 godzin» to limit w trybie nocnym."
        val reversed = "Operator gwarantuje 8 godzin działania."
        val original = ReaderArticle(first.url, "Warunki operatora", listOf(exact), false)
        val ledger = MissionEvidence.collect(listOf(ReaderMatch(original, listOf(exact))))
        val actualQuotes = MissionEvidence.quotes(ledger)
        assertThrows(IllegalArgumentException::class.java) { MissionEvidence.Quote(ledger.single(), reversed) }
        val report = MissionEvidence.report(actualQuotes, "Jedna strona.")
        val table = MissionEvidence.table(actualQuotes, "Jedna strona.")
        assertTrue(report.contains("„$exact”"))
        assertEquals(exact, OfficeFiles.rows(table, false)[1][2])
        assertFalse(report.contains(reversed))
        assertFalse(table.contains(reversed))
    }

    @Test fun thereIsNoSilentSmallQuoteCapAcrossSeveralWebSteps() {
        val sources = (1..21).map { i ->
            MissionEvidence.Source("https://example.org/source/$i", "Źródło $i",
                listOf("Pierwszy cytat $i.", "Drugi cytat $i."), false)
        }
        val all = MissionEvidence.quotes(sources)
        assertEquals(42, all.size)
        assertEquals(sources.flatMap { it.excerpts }, all.map { it.excerpt })
        val rows = OfficeFiles.rows(MissionEvidence.table(all, "Wszystkie odczytane źródła."), false)
        assertEquals(43, rows.size)
    }

    @Test fun rejectsDuplicateSourcesAndUnknownCodecShape() {
        assertTrue(runCatching { MissionEvidence.encode(listOf(sources.first(), sources.first())) }.isFailure)
        assertTrue(runCatching { MissionEvidence.decode(JSONArray().put(JSONObject().put("url", first.url))) }.isFailure)
    }

    @Test fun auditSourceCannotEscapeQuotaOrBreakSurrogatePair() {
        val long = "Długi tekst z pewnymi informacjami. ".repeat(100)
        val source = MissionEvidence.collect(listOf(ReaderMatch(first.copy(paragraphs = listOf(long)), listOf(long)))).single()
        val excerpt = source.excerpts.single()
        assertTrue(excerpt.length in 150..300)
        assertTrue(long.startsWith(excerpt))
        assertFalse(excerpt.last().isHighSurrogate())
    }
}
