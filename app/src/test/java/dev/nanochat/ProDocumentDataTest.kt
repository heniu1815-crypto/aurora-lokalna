package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ProDocumentDataTest {
    @Test fun polishQueriesIgnoreAccentsAndRankExactHigher() {
        val q = ProDocumentAlgorithms.keywords("Gdzie zapisałem instrukcję drukarki?")
        val first = ProDocumentAlgorithms.lexicalScore(q, ProDocumentAlgorithms.keywords("Instrukcję drukarki znajdziesz tutaj"), emptyList())
        val second = ProDocumentAlgorithms.lexicalScore(q, ProDocumentAlgorithms.keywords("Instrukcja uruchomienia drukarek"), emptyList())
        val last = ProDocumentAlgorithms.lexicalScore(q, ProDocumentAlgorithms.keywords("Jabłka, maliny i śliwki"), emptyList())
        assertTrue(first > second)
        assertTrue(second > last)
        assertEquals("lodz", ProDocumentAlgorithms.fold("Łódź"))
    }

    @Test fun diffKeepsDuplicateOrderAndSourceLineNumbers() {
        val diff = ProDocumentAlgorithms.diff("Start\nWspólny\nStary\nWspólny", "Start\nWspólny\nNowy\nWspólny\nKoniec")
        assertTrue(diff.contains("Dodane wiersze: 2"))
        assertTrue(diff.contains("Usunięte wiersze: 1"))
        assertTrue(diff.contains("− A:3  Stary"))
        assertTrue(diff.contains("+ B:3  Nowy"))
        assertTrue(diff.contains("+ B:5  Koniec"))
    }

    @Test fun tableGroupsLeftToRightAndPreservesMissingCell() {
        fun w(t: String, left: Int, bottom: Int) = ProWord(t, left, left + t.length * 7, bottom - 14, bottom, .98f)
        val rows = ProDocumentAlgorithms.tableRows(listOf(
            w("Produkt", 4, 25), w("Ilość", 110, 27), w("Cena", 210, 26),
            w("Sok", 4, 49), w("jabłkowy", 30, 52), w("2", 112, 50), w("8,99", 214, 50),
            w("Chleb", 5, 76), w("6,49", 211, 76),
        ))
        assertEquals(listOf("Produkt", "Ilość", "Cena"), rows[0])
        assertEquals(listOf("Sok jabłkowy", "2", "8,99"), rows[1])
        assertEquals(listOf("Chleb", "", "6,49"), rows[2])
    }

    @Test fun tableRoundTripsQuotesSeparateColumnsAndUsesNoFormula() {
        val words = listOf(
            ProWord("Opis", 2, 24, 10, 25, .92f), ProWord("Wartość", 122, 180, 10, 25, .98f),
            ProWord("Sok;\"domowy\"", 1, 101, 42, 57, .81f), ProWord("12,5", 125, 152, 40, 55, .50f),
        )
        val doc = ProDocument("zdjęcie.jpg", listOf(ProPage(null, listOf(ProLine("12,5", listOf("12,5"))), words)))
        val rows = OfficeFiles.rows(doc.tableCsv())
        assertEquals(listOf("Sok;\"domowy\"", "12,5"), rows[1])
        assertTrue(doc.reviewText().contains("[sprawdź: 12,5]"))
        assertFalse(doc.plainText().contains("[sprawdź:"))
        val zipBytes = java.io.ByteArrayOutputStream().also {
            val guardedRow = listOf("=1+1", "12,40").joinToString(";", transform = ProDocumentAlgorithms::quote)
            OfficeFiles.xlsx(it, doc.tableCsv() + '\n' + guardedRow)
        }.toByteArray()
        val sheet = java.util.zip.ZipInputStream(zipBytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && entry.name != "xl/worksheets/sheet1.xml") entry = zip.nextEntry
            checkNotNull(entry)
            zip.readBytes().toString(Charsets.UTF_8)
        }
        assertTrue(sheet.contains(">12.40</v>"))
        assertTrue(sheet.contains(">=1+1</t>"))
        assertFalse(sheet.contains("<f>"))
    }

    @Test fun citationIncludesRealPageOrLine() {
        assertEquals("umowy/a.pdf, s. 2, wiersz 4: „Fragment”", ProCitation("umowy/a.pdf", 2, 4, "Fragment").display())
        assertEquals("a.txt, wiersz 3: „Fragment”", ProCitation("a.txt", null, 3, "Fragment").display())
    }
}
