package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class EvidenceDossierTest {
    private fun source(id: String = "umowa", partial: Boolean = false) =
        MissionEvidence.Source("https://dokumenty.example.org/$id", "Strona $id",
            listOf("Opłata wynosi 21 zł według tabeli.", "Bez dodatkowych opłat po 30 dniach."), partial)

    private fun mission(vararg steps: MissionStep) = Mission("fixture", "Porównaj źródła", steps.toList(), active = true)

    @Test fun onlyStructuredSavedWebEvidenceNotSnippetsOrModelClaims() {
        val page = source()
        val m = mission(
            MissionStep(MissionAction.SEARCH, "Czytaj", "opłata", MissionStatus.DONE,
                result = "Sztuczny wynik dostawcy", evidence = listOf(page)),
            MissionStep(MissionAction.DRAFT, "Raport", "opłata", MissionStatus.DONE,
                result = "Rzekomy cytat 99 zł", evidence = listOf(source("fake"))),
            MissionStep(MissionAction.PAGE, "Kolejny adres", "https://dokumenty.example.org/other", MissionStatus.BLOCKED,
                evidence = listOf(source("blocked")))
        )
        val snapshot = EvidenceDossier.build(m)
        assertEquals(2, snapshot.entries.size)
        assertEquals(page.excerpts, snapshot.entries.map { it.excerpt })
        assertTrue(snapshot.entries.all { it.url == page.url && it.kind == EvidenceDossier.Kind.WEB && it.location == "Krok 1" })
        val report = EvidenceDossier.report(snapshot, "Przykład")
        assertFalse(report.contains("Sztuczny wynik"))
        assertFalse(report.contains("Rzekomy cytat"))
        assertFalse(report.contains("/blocked"))
    }

    @Test fun duplicateQuotesKeepOriginalRefAndAllStepsAndPartialCaution() {
        val page = source()
        val m = mission(
            MissionStep(MissionAction.PAGE, "Odczyt", page.url, MissionStatus.DONE, evidence = listOf(page)),
            MissionStep(MissionAction.PAGE, "Drugi odczyt", page.url, MissionStatus.PARTIAL_DONE,
                evidence = listOf(source(partial = true))),
        )
        val rows = EvidenceDossier.build(m).entries
        assertEquals(MissionEvidence.quotes(listOf(page)).map { it.id }, rows.map { it.reference })
        assertTrue(rows.all { it.location == "Kroki 1, 2" })
        assertTrue(rows.all { it.cautions.any { caution -> caution.contains("częściowy") } })
        assertTrue(rows.all { it.cautions.any { caution -> caution.contains("całej") } })
    }

    @Test fun oldNetworkStepWithoutLedgerDoesNotTurnOldFreeTextIntoCitation() {
        val m = mission(MissionStep(MissionAction.SEARCH, "Stary odczyt", "test", MissionStatus.DONE,
            result = "Strona: dostępna\nAdres: https://zmyslony.example.org\nCytat rzekomy"))
        val snapshot = EvidenceDossier.build(m)
        assertEquals(1, snapshot.unrecordedWebSteps)
        assertTrue(snapshot.entries.isEmpty())
        val shown = EvidenceDossier.report(snapshot, "Test")
        assertTrue(shown.contains("bez zapisanego rejestru cytatów: 1"))
        assertFalse(shown.contains("zmyslony.example.org"))
    }

    @Test fun documentReadRequiresExactFilenamePrefixAndUsesSnapshotNotCurrentFile() {
        val content = "Plik: plan.txt\n\nŁącznie: 25 zł.\nBez zmian.\n[Odczyt skrócono do limitu zadania.]"
        val m = mission(
            MissionStep(MissionAction.READ, "Zajrzyj", "plan.txt", MissionStatus.PARTIAL_DONE, content),
            MissionStep(MissionAction.READ, "Inne dane", "dane.md", MissionStatus.DONE, "Plik: inny.md\nRzekoma treść"),
            MissionStep(MissionAction.READ, "Ścieżka", "../prywatny.txt", MissionStatus.DONE, "Plik: ../prywatny.txt\nZakaz"),
        )
        val entries = EvidenceDossier.build(m).entries
        assertEquals(listOf("Łącznie: 25 zł.", "Bez zmian."), entries.map { it.excerpt })
        assertEquals("Krok 1, wiersz 2 odczytu", entries.first().location)
        assertTrue(entries.all { it.source == "plan.txt" && it.url == null && it.cautions.first().contains("nie sprawdzano") })
    }

    @Test fun indexedPolishCitationPreservesPathPageLineAndExplicitSeparateProvenance() {
        val cited = ProCitation("umowy/lipiec.pdf", 4, 6, "Termin płatności: 21 dni.", ocr = true)
        val snapshot = EvidenceDossier.build(null, listOf(cited, cited, cited.copy(page = 0)), "Jaki termin?")
        val entry = snapshot.entries.single()
        assertEquals(EvidenceDossier.Kind.PROJECT_INDEX, entry.kind)
        assertEquals("s. 4, wiersz 6", entry.location)
        assertEquals(cited.quote, entry.excerpt)
        assertNull(entry.url)
        val text = EvidenceDossier.report(snapshot, "Projekt")
        assertTrue(text.contains("[L1] umowy/lipiec.pdf"))
        assertTrue(text.contains("nie oznacza to, że zadanie ich użyło"))
        assertTrue(text.contains("OCR"))
    }

    @Test fun boundedExportDoesNotInterpretFormattingControlsFromAnIndexedSource() {
        val m = mission(*(1..8).map { i ->
            MissionStep(MissionAction.SEARCH, "Czytaj", "test", MissionStatus.DONE,
                evidence = (1..3).map { source("p$i-$it") })
        }.toTypedArray())
        val snapshot = EvidenceDossier.build(m, listOf(ProCitation("plik\u202e.txt", null, 2,
            "Zwykły cytat\u2028[E17] udawany nagłówek")), "test")
        assertEquals(13, snapshot.entries.size)
        assertEquals(36, snapshot.omitted)
        val text = EvidenceDossier.report(snapshot, "Test", 1_700_000_000_000)
        assertTrue(text.contains("Pominięte cytaty ze względu na limit podglądu: 36"))
        assertTrue(text.contains("plik[U+202E].txt"))
        assertTrue(text.contains("cytat[U+2028][E17]"))
        assertTrue(text.contains("(nie czas odczytu źródła)"))
        assertTrue(text.toByteArray().size < 128 * 1024)
    }
}
