package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class MissionCoverageTest {
    @Test fun comparisonRetainsChangedTailAndHandlesLiteralDelimiterAndLineEndings() {
        val unchanged = (1..180).joinToString("\n") { "Powtarzalny rekord nr $it" }
        val diff = MissionCoverage.diff("$unchanged\n===\nKońcowa stara cena 74\r\n",
            "$unchanged\n===\nKońcowa nowa cena 94\n")
        assertEquals(1, diff.removed); assertEquals(1, diff.added)
        assertTrue(diff.text.contains("Końcowa stara cena 74␍␊"))
        assertTrue(diff.text.contains("Końcowa nowa cena 94␊"))
        val sameTextDifferentEnding = MissionCoverage.diff("A\r\n","A\n")
        assertEquals(1,sameTextDifferentEnding.added)
        assertEquals(1,sameTextDifferentEnding.removed)
        assertEquals(0,MissionCoverage.diff("===\n","===\n").removed)
    }

    @Test fun longDeterministicDiffIsNotCutByModelExcerpt() {
        val before = (1..65).joinToString("\n") { "Stara treść $it " + "x".repeat(220) }
        val after = (1..65).joinToString("\n") { "Nowa treść $it " + "y".repeat(220) } + "\nWAŻNY KONIEC"
        val diff = MissionCoverage.diff(before,after)
        val local = listOf(MissionCoverage.Source(1,"Porównanie","a.txt → b.txt",diff.text))
        val excerpts = MissionCoverage.modelInputs(local,2_000)
        assertTrue(excerpts.single().omitted)
        assertFalse(excerpts.single().excerpt.contains("WAŻNY KONIEC"))
        val result = MissionCoverage.markdown(null,emptyList(),local,"Krótka interpretacja",
            "Model widział fragment.",131_072) { fail("Unexpected attachment"); "" }
        assertFalse(result.partial)
        assertTrue(result.body.contains("WAŻNY KONIEC"))
        assertTrue(result.body.contains("Model widział fragment."))
        assertTrue(result.body.contains("SHA-256 tekstu UTF-8: " + MissionCoverage.digest(diff.text)))
    }

    @Test fun mixedMissionPreservesAllTypedLocalResultsAndPerWebStepScope() {
        val local = listOf(
            MissionCoverage.Source(1,"Obliczenie","5×5","5×5=25"),
            MissionCoverage.Source(2,"Raport danych","ceny.csv","Pełna suma: 24\nźródło ABC"),
            MissionCoverage.Source(3,"Wymagania","rules.md","BRAK EVIDENCE_X",partial = true),
            MissionCoverage.Source(5,"Tekst","notatka.txt","AZURE-END")
        )
        val stepA = MissionCoverage.WebStep(4,2,3,"Dwie z trzech źródeł.",true)
        val stepB = MissionCoverage.WebStep(6,1,1,"Pełny odczyt wybranej strony.",false)
        val result = MissionCoverage.markdown("## Cytaty\nE-123",listOf(stepA,stepB),local,null,null,131_072) { error("Unexpected attachment") }
        val plain = result.body
        for (marker in listOf("E-123","5×5=25","Pełna suma: 24","BRAK EVIDENCE_X","AZURE-END",
            "Krok 4 (internet): 2 stron, 3 cytatów","Krok 6 (internet): 1 stron, 1 cytatów","Krok 3: wynik częściowy")) {
            assertTrue(marker,plain.contains(marker))
        }
        assertTrue(result.partial)
    }

    @Test fun tabularReportRetainsQuotedWebRowsAndAllLocalText() {
        val header = listOf("Rodzaj", "ID cytatu", "Fragment", "Tytuł źródła", "Adres źródła", "Zakres")
        val web = listOf("Cytat ze strony","E-001","Źródło cytuje 42","Wynik","https://example.test/","Zweryfikowana obecność cytatu")
        val local = MissionCoverage.Source(3,"Krok lokalny","towar.csv","A;\"B\"\r\nlinia 2")
        val result = MissionCoverage.table(listOf(header,web),
            listOf(MissionCoverage.WebStep(2,1,1,"1/1",false)),listOf(local),131_072) { error("Unexpected attachment") }
        val rows = OfficeFiles.rows(result.body,normalize = false,input = OfficeTableInput.CSV)
        assertEquals(web,rows[1])
        assertTrue(rows.any { it[0]=="Wynik lokalny" && it[2]=="A;\"B\"\r\nlinia 2" })
        assertTrue(rows.all { it.size == 6 })
        assertFalse(result.partial)
    }

    @Test fun oversizedAppendixProducesExplicitReferenceNotSilentCut() {
        val long = "ż".repeat(7_500) + " końcowa fraza"
        val source = MissionCoverage.Source(1,"Dane","lokalny.txt",long)
        val missing = MissionCoverage.Source(2,"Odczyt","pominięto.csv",null)
        val result = MissionCoverage.markdown(null,emptyList(),listOf(source,missing),null,null,3_000) {
            assertEquals(long,it.text)
            "pełny-załącznik.md"
        }
        assertTrue(result.partial)
        assertEquals(1,result.detached)
        assertTrue(result.body.contains("pełny-załącznik.md"))
        assertTrue(result.body.contains("Nie zapisano wyniku tego kroku"))
        assertTrue(result.body.encodeToByteArray().size <= 3_000)
    }

    @Test fun doNotUseMutatedFullSnapshot() {
        val exact = "A\r\nB"
        assertEquals(exact, MissionCoverage.verifiedBody(MissionCoverage.digest(exact),exact))
        assertTrue(runCatching { MissionCoverage.verifiedBody(MissionCoverage.digest(exact),"A\nB") }.isFailure)
    }
}
