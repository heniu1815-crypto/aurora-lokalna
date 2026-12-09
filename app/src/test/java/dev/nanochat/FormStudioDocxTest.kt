package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class FormStudioDocxTest {
    @Test fun wordExportKeepsPolishMultilineAndLiteralFormatting() {
        val template = FormStudioLogic.builtIns()[1]
        val draft = FormDraft("draft", "Szkic", template, mapOf("temat" to "Łódź & Śląsk", "tresc" to "**Dosłownie**\nA < B"), 0)
        val out = ByteArrayOutputStream()
        FormStudioExport.docx(out, draft)
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zipped ->
            while (true) {
                val entry = zipped.nextEntry ?: break
                entries[entry.name] = zipped.readBytes()
            }
        }
        assertEquals(setOf("[Content_Types].xml", "_rels/.rels", "word/document.xml"), entries.keys)
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        val document = parser.parse(ByteArrayInputStream(entries.getValue("word/document.xml")))
        val ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val nodes = document.getElementsByTagNameNS(ns, "t")
        val asText = (0 until nodes.length).map { nodes.item(it).textContent }
        assertTrue("Łódź & Śląsk" in asText)
        assertTrue("**Dosłownie**" in asText)
        assertTrue("A < B" in asText)
        assertFalse("Data" in asText)
        assertEquals(1, document.getElementsByTagNameNS(ns, "br").length)
    }
}
