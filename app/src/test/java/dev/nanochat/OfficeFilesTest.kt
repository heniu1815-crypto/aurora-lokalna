package dev.nanochat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Test

class OfficeFilesTest {
    private val sample = "Nazwa;Kwota;Uwagi\nŁadunek;12,50;\"złoty; żółć\"\nNIP;00123;=SUM(1)"
    @Test fun csvHandlesQuotedCellsAndGuardsFormulas() {
        assertEquals(listOf("Ładunek", "12,50", "złoty; żółć"), OfficeFiles.rows(sample)[1])
        assertTrue(OfficeFiles.csv(sample).contains("'=SUM(1)"))
    }
    @Test fun basicMarkdownTablesAndMalformedCsv() {
        assertEquals(listOf("1", "2"), OfficeFiles.rows("| A | B |\n|---|---|\n| 1 | 2 |")[1])
        assertTrue(runCatching { OfficeFiles.rows("a;b\n\"x;y") }.isFailure)
    }
    @Test fun docxAndXlsxContainCorrectXml() {
        val doc = ByteArrayOutputStream().also { OfficeFiles.docx(it, "# Potwierdzenie\nŁódź & Poznań") }
        val table = ByteArrayOutputStream().also { OfficeFiles.xlsx(it, sample) }
        assertTrue(xmlAt(doc.toByteArray(), "word/document.xml").contains("Łódź &amp; Poznań"))
        val sheet = xmlAt(table.toByteArray(), "xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("<v>12.50</v>"))
        assertTrue(sheet.contains("00123"))
        assertFalse(sheet.contains("<f>"))
    }
    @Test fun deterministicToolsUseOnlyInputs() {
        assertTrue(OfflineCommands.describe("/trasa 500 9,5 6,30 120")!!.contains("419,25"))
        assertTrue(OfflineCommands.describe("/netto 1230 23")!!.contains("1000,00"))
        assertTrue(OfflineCommands.describe("/czas 873")!!.contains("14 godz. 33 min."))
        assertNull(OfflineCommands.describe("zwykły czat"))
    }
    private fun xmlAt(zip: ByteArray, name: String): String {
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.name == name) return input.readBytes().toString(Charsets.UTF_8)
            }
        }
        error("Brak $name")
    }
}
