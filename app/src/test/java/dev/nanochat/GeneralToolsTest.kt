package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class GeneralToolsTest {
    private val files = object : UtilityFiles {
        override fun search(query: String) = "notatka.md:2 · $query"
        override fun fingerprint(name: String) = "SHA-256 z $name"
    }
    private fun exec(id:String, input:String)=GeneralTools.execute(id,input,files)

    @Test fun allThirtyHaveWorkingExamples() {
        assertEquals(30,GeneralTools.catalog.size)
        assertEquals(30,GeneralTools.catalog.map { it.id }.toSet().size)
        GeneralTools.catalog.forEach {
            assertTrue(it.id, exec(it.id,it.example).isNotBlank())
        }
    }

    @Test fun mathsChecksPriorityAndBounds() {
        assertEquals("14",exec("kalkulator","2 + 3*4"))
        assertEquals("-4",exec("kalkulator","-2^2"))
        assertEquals("512",exec("kalkulator","2^3^2"))
        assertEquals("0,25",exec("kalkulator","2^-2"))
        assertTrue(runCatching { exec("kalkulator","1/0") }.isFailure)
        assertTrue(runCatching { exec("zmiana-procentowa","0 7") }.isFailure)
        assertTrue(runCatching { exec("kalkulator","2^99") }.isFailure)
        assertTrue(exec("podziel-rachunek","10 3").contains("2 osoby po 3,33; 1 osoba po 3,34"))
        assertEquals("2048 MiB",exec("przelicz","2 GiB MiB"))
        assertEquals("32 F",exec("przelicz","0 C F"))
        assertTrue(runCatching { exec("przelicz","2 kg km") }.isFailure)
    }

    @Test fun timeZonesRejectDstAmbiguityAndGap() {
        assertEquals("28 dni",exec("dni-miedzy","2026-12-06 2027-01-03"))
        assertTrue(exec("dni-robocze","2026-12-07 2026-12-13").startsWith("5 dni"))
        assertTrue(exec("roznica-czasu","22:30 06:15").startsWith("7 godz. 45 min"))
        assertTrue(runCatching { exec("strefa-czasowa","2026-10-25T02:30 Europe/Warsaw UTC") }.isFailure)
        assertTrue(runCatching { exec("strefa-czasowa","2026-03-29T02:30 Europe/Warsaw UTC") }.isFailure)
        assertTrue(exec("strefa-czasowa","2026-10-25T02:30+02:00 Europe/Warsaw UTC").startsWith("2026-10-25T00:30"))
    }

    @Test fun textToolsKeepPolishAndDoLiteralOperations() {
        assertEquals("lodz-swieta-i-kawa",exec("slug","Łódź: Święta i kawa!"))
        assertEquals("żółć\nZebra",exec("usun-duplikaty","żółć\nZebra\nżółć"))
        assertEquals("Wycena 25 PLN",exec("zamien-tekst","[cena]\n25\nWycena [cena] PLN"))
        assertEquals("- 2: stare\n+ 2: nowe",exec("roznice-tekstu","pierwszy\nstare\n===\npierwszy\nnowe"))
        assertTrue(exec("wyciagnij-linki","https://example.org/a. ola@example.org").contains("https://example.org/a\n"))
    }

    @Test fun jsonRetainsLargeNumbersAndValidatesInput() {
        assertEquals("123456789012345678901",exec("pole-json","/a~1b\n{\"a/b\":123456789012345678901}"))
        assertEquals("\"Ola\"",exec("pole-json","/items/0\n{\"items\":[\"Ola\"]}"))
        assertTrue(runCatching { exec("formatuj-json","{x:1}") }.isFailure)
        assertTrue(runCatching { exec("formatuj-json","{\"x\":1,\"x\":2}") }.isFailure)
        assertTrue(runCatching { exec("formatuj-json","{\"x\":01}") }.isFailure)
        assertTrue(runCatching { exec("formatuj-json","[1,]") }.isFailure)
    }

    @Test fun csvDetectsShapeAndProtectsSpreadsheetOutput() {
        val ragged=exec("sprawdz-csv","A;B\n1;2\n3;4;5")
        assertTrue(ragged.contains("Nierówne wiersze"))
        assertTrue(runCatching { exec("filtruj-csv","A\n3\nA;B\n3;4;5") }.isFailure)
        val filtered=exec("filtruj-csv","Miasto\nłódź\nMiasto;Wartość\nŁódź;=2+2\nKraków;OK")
        assertTrue(filtered.contains("\"'=2+2\""))
        val sorted=exec("sortuj-csv","Punkty | desc\nOsoba;Punkty\nA;9\nB;20")
        assertTrue(sorted.lines()[1].contains("\"20\""))
        assertTrue(exec("csv-do-json","Kod;Nazwa\n0012;Lampka").contains("\"0012\""))
    }
}
