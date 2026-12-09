package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Three actual independent inputs for each catalog item. File dispatch uses a fixture adapter, not Android UI. */
@RunWith(Parameterized::class)
class AuditUtilityMatrixTest(private val spec: Case) {
    data class Case(val id: String, val boundary: String, val boundaryContains: String?, val alternative: String, val contains: String) {
        override fun toString() = id
    }
    private val files = object : UtilityFiles {
        override fun search(query: String) = if (query == "nie-ma") "Brak wyników" else "źródło.md:$query"
        override fun fingerprint(name: String): String {
            require(name == "notatka.md")
            return "evidence-$name"
        }
    }
    private fun exec(s: String) = GeneralTools.execute(spec.id, s, files)
    @Test fun exampleProducesOutput() {
        val example = checkNotNull(GeneralTools.tool(spec.id)).example
        assertTrue(exec(example).isNotBlank())
    }
    @Test fun boundaryIsHandledExplicitly() {
        val wanted = spec.boundaryContains
        if (wanted == null) assertTrue(runCatching { exec(spec.boundary) }.isFailure)
        else assertTrue(exec(spec.boundary).contains(wanted))
    }
    @Test fun alternativeIsCalculatedOrPreserved() {
        val result = exec(spec.alternative)
        assertTrue(result, result.contains(spec.contains))
    }
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun cases(): Iterable<Case> = listOf(
            Case("kalkulator","1/0",null,"7 + 4","11"),
            Case("procent","bad 2",null,"200 16","32"),
            Case("zmiana-procentowa","0 7",null,"100 70","-30%"),
            Case("proporcja","0 3 4",null,"5 20 2","8"),
            Case("podziel-rachunek","10 0",null,"10 3","1 osoba po 3,34"),
            Case("statystyki","",null,"1; 2; 3; 4","Mediana: 2,5"),
            Case("przelicz","2 kg km",null,"-40 C F","-40 F"),
            Case("dni-miedzy","2025-02-29 2025-03-01",null,"2024-03-01 2024-02-28","-2 dni"),
            Case("data-plus","2025-02-29 1",null,"2024-03-01 -1","2024-02-29"),
            Case("dni-robocze","2026-12-13 2026-12-12",null,"2026-12-12 2026-12-13","0 dni"),
            Case("strefa-czasowa","2026-03-29T02:30 Europe/Warsaw UTC",null,"2026-10-25T02:30+02:00 Europe/Warsaw UTC","2026-10-25T00:30"),
            Case("roznica-czasu","24:00 01:00",null,"23:50 00:01","11 min"),
            Case("analizuj-tekst","","Wiersze: 0","Żółć\nDrugi wiersz","Słowa: 3"),
            Case("oczysc-tekst","  ","pusty wynik","A\u00A0  B\r\n\r\nC","A B\n\nC"),
            Case("usun-duplikaty","\n ","pusty wynik","Łódź\nLodz\nŁódź","Łódź\nLodz"),
            Case("sortuj-linie","","pusty wynik","żaba\nzebra\nłódź","łódź\nzebra\nżaba"),
            Case("zamien-tekst","\nA\nTekst",null,"X\n\nA X B","A  B"),
            Case("znajdz-w-tekscie","zzz\nAla","Brak pasujących","łódź\nAla\nŁódź","2: Łódź"),
            Case("roznice-tekstu","dwa wiersze\nbez podziału",null,"a\nb\n===\na\nc","+ 2: c"),
            Case("slug","!?","Nie znaleziono","Łódź i żółć","lodz-i-zolc"),
            Case("wyciagnij-linki","bez adresu","Nie znaleziono","https://example.org/a. https://example.org/a","Linki (1)"),
            Case("formatuj-json","{\"x\":1,\"x\":2}",null,"{\"x\":123456789012345678901}","123456789012345678901"),
            Case("pole-json","/x~2\n{\"x\":9}",null,"/a~1b/0\n{\"a/b\":[12]}","12"),
            Case("sprawdz-csv","A;B\n1;2;3","Nierówne wiersze","A;B\n\"a;b\";x","Struktura poprawna"),
            Case("filtruj-csv","Y\nB\nA;B\nA;B",null,"A\nł\nA;B\nŁódź;=2+2","'="),
            Case("sortuj-csv","A | zs\nA;B\n2;x",null,"Punkty | asc\nImię;Punkty\nA;20\nB;9","\"B\";\"9\""),
            Case("csv-do-json","A;A\n1;2",null,"Kod;Nazwa\n0007;x","\"0007\""),
            Case("szukaj-w-plikach","x",null,"zielony","źródło.md:zielony"),
            Case("odcisk-pliku","nie-ma.md",null,"notatka.md","evidence-notatka.md"),
            Case("losuj","3\nA\nB",null,"1\nXY\nXY","1. XY"),
        ).also { checks -> require(checks.map { it.id }.toSet() == GeneralTools.catalog.map { it.id }.toSet()) }
    }
}
