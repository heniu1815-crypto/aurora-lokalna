package dev.nanochat

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

enum class OfficeTableInput { AUTO, CSV, MARKDOWN }

object OfficeFiles {
    private const val CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    private val BLOCK = Regex("^\\s*```[a-zA-Z0-9_-]*\\s*$")
    private val DECIMAL = Regex("^-?(?:0|[1-9][0-9]{0,11})(?:[.,][0-9]{1,6})?$")
    private val DELIMITERS = listOf(';', '\t', ',')
    private val MARKDOWN_RULE = Regex(":?-{2,}:?")
    private val WHOLE_FENCE = Regex("""\A[ \t]*(`{3,}|~{3,})(?:csv|tsv|md|markdown)?[ \t]*\r?\n([\s\S]*)\r?\n\1[ \t]*(?:\r?\n)?\z""", RegexOption.IGNORE_CASE)
    private const val MAX_TABLE_ROWS = 1001 // one header and at most 1000 data records
    private const val MAX_TABLE_COLUMNS = 60
    private const val MAX_TABLE_CELL = 16_384
    private const val SHEET_PATH = "xl/worksheets/sheet1.xml"

    private fun xml(text: String): String = buildString(text.length + 24) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                38 -> append("&amp;")
                60 -> append("&lt;")
                62 -> append("&gt;")
                34 -> append("&quot;")
                39 -> append("&apos;")
                // A literal CR in XML text is normalized to LF during parsing.
                13 -> append("&#13;")
                9, 10, in 32..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(cp)
            }
        }
    }

    private fun bundle(out: OutputStream, files: Map<String,String>) {
        // Finish the ZIP without closing the caller's AtomicFile stream.
        val sink = object : java.io.FilterOutputStream(out) {
            override fun close() { flush() }
        }
        ZipOutputStream(sink).use { zip ->
            files.forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(body.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
        }
    }

    private fun types(vararg types: Pair<String,String>) =
        XML + "<Types xmlns=\"$CT\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            types.joinToString("") { (name, mime) -> "<Override PartName=\"/$name\" ContentType=\"$mime\"/>" } + "</Types>"
    private fun rel(target: String, kind: String) = XML + "<Relationships xmlns=\"$PKG_REL\"><Relationship Id=\"rId1\" Type=\"$OFFICE_REL/$kind\" Target=\"$target\"/></Relationships>"

    fun docx(out: OutputStream, text: String) {
        val paragraphs = text.lineSequence().filterNot { BLOCK.matches(it) }.joinToString("") { raw ->
            val h = Regex("^(#{1,6})\\s+").find(raw)
            val bold = h != null
            val props = if (bold) "<w:rPr><w:b/><w:sz w:val=\"${if (h?.groupValues?.get(1) == "#") 34 else 28}\"/></w:rPr>" else ""
            val value = raw.replace(Regex("^#{1,6}\\s+"), "").replace(Regex("^[-*] "), "• ").replace("**", "")
            "<w:p><w:r>$props<w:t xml:space=\"preserve\">${xml(value)}</w:t></w:r></w:p>"
        }
        bundle(out, linkedMapOf(
            "[Content_Types].xml" to types("word/document.xml" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"),
            "_rels/.rels" to rel("word/document.xml","officeDocument"),
            "word/document.xml" to XML + "<w:document xmlns:w=\"$WORD\"><w:body>$paragraphs<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr></w:body></w:document>"
        ))
    }

    /**
     * CSV means delimited text, never Markdown or fence syntax. AUTO is for user/model
     * drafts: recognise only a leading Markdown header+rule (or unwrap one outer fence).
     * normalize=false permits unequal widths for diagnostics, without changing any cell.
     * A table created for export must have a rectangular shape; it is never padded.
     */
    fun rows(src: String, normalize: Boolean = true, input: OfficeTableInput = OfficeTableInput.AUTO): List<List<String>> {
        val original = src.removePrefix("\uFEFF")
        val clean = if (input == OfficeTableInput.AUTO) WHOLE_FENCE.matchEntire(original)?.groupValues?.get(2) ?: original
            else original
        require(clean.isNotBlank()) { "Brak danych tabeli." }
        val matrix = if (input == OfficeTableInput.MARKDOWN || input == OfficeTableInput.AUTO && hasMarkdownHeader(clean))
            markdownRows(clean) else delimitedRows(clean)
        return checked(matrix, normalize)
    }

    private fun hasMarkdownHeader(text: String): Boolean {
        val leading = text.lineSequence().dropWhile(String::isBlank).take(2).toList()
        val first = leading.firstOrNull()?.let(::markdownRow) ?: return false
        val rule = leading.getOrNull(1)?.let(::markdownRow) ?: return false
        return first.size == rule.size && rule.all(MARKDOWN_RULE::matches)
    }

    private fun markdownRows(text: String): List<List<String>> {
        require(hasMarkdownHeader(text)) { "Tabela Markdown musi zaczynać się od nagłówka i wiersza separatorów z myślnikami." }
        val lines = text.lines().dropWhile(String::isBlank).dropLastWhile(String::isBlank)
        return lines.mapIndexedNotNull { i, line ->
            if (i == 1) null else markdownRow(line) ?: error("Wiersz ${i + 1} nie należy do jednej tabeli Markdown.")
        }
    }

    private fun markdownRow(raw: String): List<String>? {
        val text = raw.trim()
        if (text.length < 2 || text.first() != '|' || text.last() != '|') return null
        var slashCount = 0
        var end = text.lastIndex - 1
        while (end >= 0 && text[end] == '\\') { slashCount++; end-- }
        if (slashCount % 2 != 0) return null
        val cells = mutableListOf<String>()
        val value = StringBuilder()
        var i = 1
        while (i < text.lastIndex) {
            val c = text[i++]
            when {
                c == '\\' && i < text.lastIndex && text[i] in "\\|" -> value.append(text[i++])
                c == '|' -> { cells += value.toString().trim(); value.setLength(0) }
                else -> value.append(c)
            }
        }
        cells += value.toString().trim()
        return cells
    }

    private fun delimitedRows(body: String): List<List<String>> {
        val sep = detectedCsvDelimiter(body)
        val matrix = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var state = 0 // 0 field start, 1 unquoted, 2 quoted, 3 after closing quote
        var line = 1
        var i = 0
        fun character(c: Char) {
            require(cell.length < MAX_TABLE_CELL) { "Komórka CSV w linii $line przekracza $MAX_TABLE_CELL znaków." }
            cell.append(c)
        }
        fun endCell() {
            require(row.size < MAX_TABLE_COLUMNS) { "Tabela przekracza $MAX_TABLE_COLUMNS kolumn (linia $line)." }
            row += cell.toString()
            cell.setLength(0)
            state = 0
        }
        fun endRow() {
            endCell()
            require(matrix.size < MAX_TABLE_ROWS) { "Tabela przekracza 1000 rekordów danych." }
            matrix += row.toList()
            row = mutableListOf()
        }
        while (i < body.length) {
            val c = body[i++]
            if (c == '\n' || c == '\r') {
                val crLf = c == '\r' && body.getOrNull(i) == '\n'
                if (state == 2) {
                    character(c)
                    if (crLf) character('\n')
                } else if (matrix.isEmpty() && row.isEmpty() && cell.isBlank() && state != 3) {
                    // Skip blank preamble, but never silently remove any record after the header.
                    cell.setLength(0)
                    state = 0
                } else endRow()
                if (crLf) i++
                line++
                continue
            }
            when (state) {
                2 -> if (c != '"') character(c) else if (body.getOrNull(i) == '"') { character('"'); i++ } else state = 3
                3 -> when (c) {
                    sep -> endCell()
                    ' ', '\t' -> Unit
                    else -> error("Niedozwolony znak po zamknięciu cytowanej komórki CSV (linia $line).")
                }
                else -> when (c) {
                    sep -> endCell()
                    '"' -> {
                        require(state == 0) { "Cudzysłów w niecytowanej komórce CSV (linia $line)." }
                        state = 2
                    }
                    else -> { character(c); state = 1 }
                }
            }
        }
        require(state != 2) { "Tabela ma niedomknięty cudzysłów." }
        if (state != 0 || row.isNotEmpty() || cell.isNotEmpty()) endRow()
        return matrix
    }

    /** Infer only from the first nonblank logical record, not from lines inside quoted values. */
    fun detectedCsvDelimiter(raw: String): Char {
        val text = raw.removePrefix("\uFEFF")
        var quoted = false
        var active = false
        var i = 0
        val counts = IntArray(DELIMITERS.size)
        while (i < text.length) {
            val c = text[i++]
            if (c == '"') {
                active = true
                if (quoted && text.getOrNull(i) == '"') i++ else quoted = !quoted
            } else if (!quoted) {
                val index = DELIMITERS.indexOf(c)
                if (index >= 0) { counts[index]++; active = true }
                else if (c == '\r' || c == '\n') { if (active) break }
                else if (!c.isWhitespace()) active = true
            }
        }
        val max = counts.maxOrNull() ?: return ';'
        if (max == 0) return ';'
        require(counts.count { it == max } == 1) {
            "Nagłówek CSV ma niejednoznaczny separator. Użyj jednego separatora i zacytuj pola, które go zawierają."
        }
        return DELIMITERS[counts.indexOf(max)]
    }

    private fun checked(matrix: List<List<String>>, rectangular: Boolean): List<List<String>> {
        require(matrix.isNotEmpty() && matrix.size <= MAX_TABLE_ROWS && matrix.all { it.size in 1..MAX_TABLE_COLUMNS }) {
            "Limit tabeli: nagłówek, 1000 rekordów danych i 60 kolumn."
        }
        require(matrix.all { row -> row.all { it.length <= MAX_TABLE_CELL } }) { "Komórka tabeli jest zbyt długa." }
        if (rectangular) {
            val width = matrix.first().size
            val bad = matrix.indexOfFirst { it.size != width }
            if (bad >= 0) error("Nierówna tabela: wiersz ${bad + 1} ma ${matrix[bad].size} kolumn zamiast $width. Nie zapisano zmienionych danych.")
        }
        return matrix
    }

    /** A literal semicolon CSV record, before format-specific spreadsheet safety policy. */
    internal fun csvRecord(row: List<String>, delimiter: Char = ';'): String =
        row.joinToString(delimiter.toString()) { cell -> "\"${cell.replace("\"", "\"\"")}\"" }

    /** Spreadsheet formula defenses on CSV export; XLSX always uses plain strings for non-numbers. */
    fun csv(src: String, input: OfficeTableInput = OfficeTableInput.AUTO, delimiter: Char = ';'): String {
        require(delimiter in DELIMITERS) { "Nieobsługiwany separator CSV." }
        return "\uFEFF" + rows(src, input = input).joinToString("\r\n", postfix = "\r\n") { row ->
            csvRecord(row.map { cell ->
                val trimmed = cell.trimStart()
                if (trimmed.firstOrNull() in listOf('=','+','-','@') && !DECIMAL.matches(trimmed)) "'$cell" else cell
            }, delimiter)
        }
    }

    fun xlsx(out: OutputStream, src: String, input: OfficeTableInput = OfficeTableInput.AUTO) {
        val rows = rows(src, input = input)
        require(rows.all { row -> row.all { cell -> cell.codePoints().allMatch(::xmlValueCharacter) } }) {
            "Tabela zawiera znaki niedozwolone w XLSX. Usuń je z danych przed eksportem."
        }
        val body = rows.mapIndexed { index, row ->
            val cells = row.mapIndexed { c, value ->
                val ref = columnName(c) + (index + 1)
                if (index>0 && DECIMAL.matches(value)) "<c r=\"$ref\"><v>${value.replace(',','.')}</v></c>"
                else "<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value)}</t></is></c>"
            }.joinToString("")
            "<row r=\"${index + 1}\">$cells</row>"
        }.joinToString("")
        val width=rows.first().size
        bundle(out, linkedMapOf(
            "[Content_Types].xml" to types("xl/workbook.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml","xl/worksheets/sheet1.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"),
            "_rels/.rels" to rel("xl/workbook.xml","officeDocument"),
            "xl/workbook.xml" to XML + "<workbook xmlns=\"$SHEET\" xmlns:r=\"$OFFICE_REL\"><sheets><sheet name=\"Dane\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to rel("worksheets/sheet1.xml","worksheet"),
            SHEET_PATH to XML + "<worksheet xmlns=\"$SHEET\"><cols><col min=\"1\" max=\"$width\" width=\"22\" customWidth=\"1\"/></cols><sheetData>$body</sheetData></worksheet>"
        ))
    }

    /** Verify the values, positions and types of our own one-sheet XLSX, not arbitrary workbook import. */
    internal fun verifyXlsx(inputStream: InputStream, source: String, input: OfficeTableInput = OfficeTableInput.AUTO) {
        val expected = rows(source, input = input)
        val packageEntries = setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", SHEET_PATH)
        val found = HashSet<String>()
        var worksheet: String? = null
        ZipInputStream(inputStream).use { zip ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zip.nextEntry ?: break
                check(entry.name in packageEntries && found.add(entry.name) && !entry.isDirectory) {
                    "Nieoczekiwana część skoroszytu."
                }
                val limit = if (entry.name == SHEET_PATH) 8 * 1024 * 1024 else 64 * 1024
                val bytes = ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    check(bytes.size() + n <= limit) { "Część XLSX przekracza limit weryfikacji." }
                    bytes.write(buffer, 0, n)
                }
                check(bytes.size() > 0) { "Pusta część skoroszytu." }
                if (entry.name == SHEET_PATH)
                    worksheet = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString()
            }
        }
        check(found == packageEntries) { "Brak części skoroszytu." }
        val xml = checkNotNull(worksheet)
        // Generated sheets contain no markup declarations. Reject all of them before parsing,
        // including DTDs/entities, and never resolve an external resource.
        check(!xml.contains("<!")) { "Nieobsługiwana deklaracja w XML arkusza." }
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val reader = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> throw SAXException("Zewnętrzne źródło XML jest niedozwolone.") }
        }
        val root = reader.parse(InputSource(StringReader(xml))).documentElement
        check(root.localName == "worksheet" && root.namespaceURI == SHEET)
        val sheetData = children(root).singleOrNull { it.localName == "sheetData" && it.namespaceURI == SHEET }
            ?: error("Brak danych arkusza.")
        val rows = children(sheetData)
        check(rows.size == expected.size) { "Liczba wierszy XLSX nie odpowiada wejściu." }
        rows.forEachIndexed { index, row ->
            check(row.localName == "row" && row.namespaceURI == SHEET && row.getAttribute("r") == (index + 1).toString())
            val cells = children(row)
            check(cells.size == expected[index].size) { "Liczba komórek XLSX nie odpowiada wejściu." }
            cells.forEachIndexed { column, cell ->
                check(cell.localName == "c" && cell.namespaceURI == SHEET &&
                    cell.getAttribute("r") == columnName(column) + (index + 1))
                val value = expected[index][column]
                val leaf = if (index > 0 && DECIMAL.matches(value)) {
                    check(cell.getAttribute("t").isEmpty())
                    child(cell, "v")
                } else {
                    check(cell.getAttribute("t") == "inlineStr")
                    child(child(cell, "is"), "t")
                }
                val text = if (index > 0 && DECIMAL.matches(value)) value.replace(',', '.') else value
                check(children(leaf).isEmpty() && leaf.textContent == text) { "Treść komórki XLSX nie odpowiada wejściu." }
            }
        }
    }

    private fun children(element: Element): List<Element> = element.childNodes.let { nodes ->
        (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun child(element: Element, localName: String): Element {
        val node = children(element).singleOrNull() ?: error("Niejednoznaczna zawartość komórki.")
        check(node.localName == localName && node.namespaceURI == SHEET)
        return node
    }

    private fun columnName(n: Int): String {
        var a = n + 1
        var s = ""
        while (a > 0) { a--; s = ('A'.code + a % 26).toChar() + s; a /= 26 }
        return s
    }

    private fun xmlValueCharacter(cp: Int) = when (cp) {
        9, 10, 13, in 32..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> true
        else -> false
    }
}
