package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class PdfReportContentTest {
    @Test fun verbatimTextKeepsMarkdownLikeCharactersAndNoAddedStructure() {
        val raw = "# Łódź\n**ważne**\n- dwie sztuki\nA * B"
        val actual = PdfReportContent.prepare(raw, literal = true)
        assertEquals(raw, actual.text)
        assertTrue(actual.headings.isEmpty())
    }

    @Test fun formatsHeadingsWithoutLosingTheirTextOrBody() {
        val actual = PdfReportContent.prepare("# Wynik\n## **Łódź**\n- 3 sztuki\n12 **z loterii", literal = false)
        assertEquals("Wynik\nŁódź\n• 3 sztuki\n12 **z loterii", actual.text)
        assertEquals(listOf(1, 2), actual.headings.map { it.level })
        assertEquals(listOf("Wynik", "Łódź"), actual.headings.map { actual.text.substring(it.start, it.end) })
    }

    @Test fun preservesCodeThatLooksLikeHeadingOrBullet() {
        val raw = "# Raport\n~~~text\n# nie nagłówek\n- brak podmiany\n~~~\n## Koniec"
        val actual = PdfReportContent.prepare(raw, literal = false)
        assertTrue(actual.text.contains("# nie nagłówek\n- brak podmiany"))
        assertEquals(listOf("Raport", "Koniec"), actual.headings.map { actual.text.substring(it.start, it.end) })
    }
}
