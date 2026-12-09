package dev.nanochat

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class OfficeCsvFidelityTest {
    private val sheet = "xl/worksheets/sheet1.xml"
    private val ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val multiline = "  Opis zażółć\r\n|dane|nie nagłówek|\r\n|---|---|\n|dalej|wartość|\r\n```csv\r\n cytat \"w środku\"; koniec  "
    private val records = listOf(
        listOf("ID", "Opis", "Kwota", "Eksport"),
        listOf("001", multiline, "1,20", "=SUM(4)"),
        listOf("002", "separator; i przecinek,", "-2,50", "   "),
        listOf("", "", "", ""), // explicitly present record, not a trailing file newline
        listOf("003", "wiersz po pustym", "", "@literal"),
    )
    private val fixture = records.joinToString("\r\n", postfix = "\r\n", transform = OfficeFiles::csvRecord)

    @Test fun csvMultilineQuotedMarkdownAndFencesRoundTripToXlsxGoldenCells() {
        assertEquals(records, OfficeFiles.rows(fixture, input = OfficeTableInput.CSV))
        assertEquals(records, OfficeFiles.rows(fixture)) // AUTO never looks inside later CSV records.
        val xml = workbook(fixture, OfficeTableInput.CSV)
        val rows = xml.getElementsByTagNameNS(ns, "row")
        val cells = xml.getElementsByTagNameNS(ns, "c")
        assertEquals(5, rows.length)
        assertEquals(20, cells.length)
        assertEquals(0, xml.getElementsByTagNameNS(ns, "f").length)
        records.forEachIndexed { index, expected ->
            val row = rows.item(index) as Element
            assertEquals((index + 1).toString(), row.getAttribute("r"))
            val columns = row.getElementsByTagNameNS(ns, "c")
            assertEquals(4, columns.length)
            expected.forEachIndexed { col, value ->
                val cell = columns.item(col) as Element
                assertEquals(('A' + col).toString() + (index + 1), cell.getAttribute("r"))
                if (col == 2 && index in 1..2) {
                    assertEquals(value.replace(',', '.'), cell.getElementsByTagNameNS(ns, "v").item(0).textContent)
                } else {
                    assertEquals("inlineStr", cell.getAttribute("t"))
                    assertEquals(value, cell.getElementsByTagNameNS(ns, "t").item(0).textContent)
                }
            }
        }
    }

    @Test fun csvEscapesFormulaLookingCellsWhilePreservingRowsAndExactSharedText() {
        val text = OfficeFiles.csv(fixture, OfficeTableInput.CSV)
        assertTrue(text.startsWith("\uFEFF"))
        val expected = records.toMutableList()
        expected[1] = records[1].toMutableList().apply { set(3, "'=SUM(4)") }
        expected[4] = records[4].toMutableList().apply { set(3, "'@literal") }
        assertEquals(expected, OfficeFiles.rows(text, input = OfficeTableInput.CSV))
    }

    @Test fun knownCsvNeverInterpretsMarkdownEvenAtStart() {
        val value = "|Jedno pole|\n|---|\n|Słowo|"
        val literal = listOf(listOf("|Jedno pole|"), listOf("|---|"), listOf("|Słowo|"))
        assertEquals(literal, OfficeFiles.rows(value, input = OfficeTableInput.CSV))
        assertEquals(listOf(listOf("Jedno pole"), listOf("Słowo")), OfficeFiles.rows(value, input = OfficeTableInput.MARKDOWN))
    }

    @Test fun refusesRaggedRowsInsteadOfPaddingOrDroppingThem() {
        val source = "A;B\n1;2\n3\n4;5"
        assertEquals(listOf(2, 2, 1, 2), OfficeFiles.rows(source, normalize = false, input = OfficeTableInput.CSV).map { it.size })
        assertTrue(runCatching { OfficeFiles.csv(source, OfficeTableInput.CSV) }.isFailure)
        val sink = ByteArrayOutputStream()
        assertTrue(runCatching { OfficeFiles.xlsx(sink, source, OfficeTableInput.CSV) }.isFailure)
        assertEquals(0, sink.size())
        assertTrue(runCatching { OfficeFiles.rows("|A|B|\n|--|--|\n|a|\n") }.isFailure)
        assertTrue(runCatching { OfficeFiles.rows("|A|B|\n|--|--|\n|a|b|\nnie używaj jako tabeli\n") }.isFailure)
    }

    @Test fun strictQuoteBoundariesAndLogicalHeaderSupportDifferentDelimiters() {
        assertEquals(listOf(listOf("A\r\nheader\tcontinued", "B"), listOf("x", "y")),
            OfficeFiles.rows("\"A\r\nheader\tcontinued\"\tB\n\"x\"\ty", input = OfficeTableInput.CSV))
        assertEquals(listOf(listOf("A", "B"), listOf("a", "b")),
            OfficeFiles.rows("```csv\nA,B\na,b\n```", input = OfficeTableInput.AUTO))
        for (invalid in listOf("a;b\n\"tekst\"po;b", "a;b\nnie\"cytowany;b", "a;b\n\"otwarty;b", "a,b;c\n1,2;3")) {
            assertTrue(invalid, runCatching { OfficeFiles.rows(invalid, input = OfficeTableInput.CSV) }.isFailure)
        }
    }

    @Test fun supportsOneThousandDataRecordsAndRejectsImpossibleXmlBeforeWriting() {
        val csv = "nagłówek\n" + (1..1000).joinToString("\n")
        assertEquals(1001, OfficeFiles.rows(csv, input = OfficeTableInput.CSV).size)
        assertTrue(runCatching { OfficeFiles.rows(csv + "\n1001", input = OfficeTableInput.CSV) }.isFailure)
        val sink = ByteArrayOutputStream()
        assertTrue(runCatching { OfficeFiles.xlsx(sink, "Pole\nDane\u0000", OfficeTableInput.CSV) }.isFailure)
        assertEquals(0, sink.size())
    }

    @Test fun runtimeVerificationRejectsAWorkbookWithChangedCellOrRecord() {
        val bytes = ByteArrayOutputStream().also { OfficeFiles.xlsx(it, fixture, OfficeTableInput.CSV) }.toByteArray()
        OfficeFiles.verifyXlsx(bytes.inputStream(), fixture, OfficeTableInput.CSV)
        val changed = fixture.replace("1,20", "1,25")
        val missing = records.dropLast(1).joinToString("\r\n", transform = OfficeFiles::csvRecord)
        assertTrue(runCatching { OfficeFiles.verifyXlsx(bytes.inputStream(), changed, OfficeTableInput.CSV) }.isFailure)
        assertTrue(runCatching { OfficeFiles.verifyXlsx(bytes.inputStream(), missing, OfficeTableInput.CSV) }.isFailure)
    }

    private fun workbook(source: String, input: OfficeTableInput): org.w3c.dom.Document {
        val bytes = ByteArrayOutputStream().also { OfficeFiles.xlsx(it, source, input) }.toByteArray()
        val xml = ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && entry.name != sheet) entry = zip.nextEntry
            assertNotNull(entry)
            zip.readBytes()
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(xml.inputStream())
    }
}
