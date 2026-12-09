package dev.nanochat

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal const val PRO_DOC_MAX_TEXT = 48_000

internal data class ProWord(
    val text: String,
    val left: Int,
    val right: Int,
    val top: Int,
    val bottom: Int,
    val confidence: Float,
) {
    val height get() = (bottom - top).coerceAtLeast(1)
    val centerY get() = (top + bottom) / 2
    val needsReview get() = confidence in 0f..<0.72f
}

internal data class ProLine(val text: String, val uncertain: List<String> = emptyList())

internal data class ProPage(
    val number: Int?,
    val lines: List<ProLine>,
    val words: List<ProWord> = emptyList(),
    val ocr: Boolean = false,
)

internal data class ProDocument(val name: String, val pages: List<ProPage>, val limitation: String? = null) {
    fun plainText(): String = format(false)
    fun reviewText(): String = format(true)
    private fun format(review: Boolean): String = buildString {
        for (page in pages) {
            if (isNotEmpty()) append("\n\n")
            page.number?.let { append("## Strona ").append(it).append('\n') }
            page.lines.forEach { line ->
                if (line.text.isNotBlank()) {
                    append(line.text)
                    if (review && line.uncertain.isNotEmpty())
                        append("  [sprawdź: ").append(line.uncertain.joinToString(", ")).append(']')
                }
                append('\n')
            }
        }
        limitation?.let { append("\n[").append(it).append(']') }
    }.trimEnd()

    fun tableCsv(): String {
        val tablePages = pages.filter { it.words.isNotEmpty() }
        require(tablePages.isNotEmpty()) { "Do odczytu układu tabeli wybierz zdjęcie lub skan. PDF z warstwą tekstową odczytasz jako tekst." }
        val table = tablePages.flatMap { ProDocumentAlgorithms.tableRows(it.words) }.take(1000)
        require(table.isNotEmpty()) { "Nie udało się odczytać wierszy." }
        return table.joinToString("\n") { row ->
            row.take(60).joinToString(";") { ProDocumentAlgorithms.quote(it) }
        }.take(PRO_DOC_MAX_TEXT).let {
            // Never hand the parser a partially quoted row.
            if (it.length == PRO_DOC_MAX_TEXT) it.substringBeforeLast('\n', "") else it
        }.also { require(it.isNotBlank()) { "Tabela jest za duża; wybierz mniejszy skan." } }
    }
}

internal data class ProCitation(
    val file: String,
    val page: Int?,
    val line: Int,
    val quote: String,
    val ocr: Boolean? = null,
) {
    fun display() = if (page == null) "$file, wiersz $line: „$quote”" else "$file, s. $page, wiersz $line: „$quote”"
}

internal object ProDocumentAlgorithms {
    private val tokens = Regex("[\\p{L}\\p{N}]+")
    private val accents = Regex("\\p{M}+")
    private val common = setOf("gdzie", "mam", "czy", "jak", "znajdz", "wyszukaj", "szukaj",
        "zapisalem", "zapisalam", "jest", "jestem", "ktory", "ktora", "ktore", "moje", "oraz",
        "przez", "podaj", "dokument", "pliku", "pliki", "plik",
        "od", "do", "we", "na", "te", "to", "ile", "kiedy", "jaki", "jaka", "jakie", "co", "mi", "tym", "lub",
        "za", "ze", "dla", "mnie", "wskaz")
    fun fold(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(accents, "").replace('ł','l')
    fun keywords(text: String) = tokens.findAll(fold(text)).map { it.value }
        .filter { it.length >= 2 && it !in common }.distinct().take(24).toList()

    fun lexicalScore(query: List<String>, quote: List<String>, file: List<String>): Float {
        if (query.isEmpty()) return 0f
        var points = 0f
        for (q in query) {
            val prefix = q.take((q.length - 2).coerceAtLeast(1))
            points += when {
                q in quote -> 1f
                q in file -> .72f
                q.length >= 5 && quote.any { it.startsWith(prefix) } -> .50f
                else -> 0f
            }
        }
        if (query.size > 1 && quote.joinToString(" ").contains(query.joinToString(" "))) points += .25f
        return points / query.size
    }

    fun quote(cell: String) = "\"" + cell.replace("\"", "\"\"") + "\""

    /** Estimate row positions from word boxes and use repeated cell starts to align uneven rows. */
    fun tableRows(words: List<ProWord>): List<List<String>> {
        val usable = words.filter { it.right > it.left && it.bottom > it.top }.take(12_000)
        if (usable.isEmpty()) return emptyList()
        val height = usable.map { it.height }.sorted()[usable.size / 2]
        data class Row(val y: Int, val words: MutableList<ProWord>)
        val rows = mutableListOf<Row>()
        usable.sortedWith(compareBy<ProWord> { it.centerY }.thenBy { it.left }).forEach { w ->
            val row = rows.lastOrNull()?.takeIf { abs(it.y - w.centerY) <= max(4f, height * .44f) }
            if (row == null) rows += Row(w.centerY, mutableListOf(w))
            else row.words += w
        }
        data class Cell(val left: Int, val words: MutableList<String>)
        val split = rows.map { row ->
            var lastRight = Int.MIN_VALUE / 2
            val cells = mutableListOf<Cell>()
            for (w in row.words.sortedBy { it.left }) {
                if (cells.isEmpty() || (w.left - lastRight) >= max(height * .85f, 9f)) {
                    cells += Cell(w.left, mutableListOf(w.text))
                } else cells.last().words += w.text
                lastRight = max(lastRight, w.right)
            }
            cells
        }
        val examples = split.filter { it.size > 1 }
        if (examples.isEmpty()) return split.map { row -> row.map { it.words.joinToString(" ") } }
        // Keep only common starts; an occasional extra delimiter should not create blank columns.
        val anchors = mutableListOf<Pair<Int, Int>>()
        for (start in examples.flatMap { it.map { cell -> cell.left } }.sorted()) {
            val previous = anchors.lastOrNull()
            if (previous != null && abs(previous.first - start) < height * .85f)
                anchors[anchors.lastIndex] = ((previous.first * previous.second + start) / (previous.second + 1)) to (previous.second + 1)
            else anchors += start to 1
        }
        val columns = anchors.filter { it.second >= max(1, (examples.size * .20f).roundToInt()) }.map { it.first }.take(60)
        if (columns.size < 2) return split.map { row -> row.map { it.words.joinToString(" ") } }
        return split.map { row ->
            val cells = MutableList(columns.size) { "" }
            row.forEach { cell ->
                val nearest = columns.indices.minBy { abs(columns[it] - cell.left) }
                cells[nearest] = (cells[nearest] + " " + cell.words.joinToString(" ")).trim()
            }
            cells
        }
    }

    /** Line-based exact comparison; changes preserve the original line numbers. */
    fun diff(first: String, second: String): String {
        val fixedA = first.lines()
        val fixedB = second.lines()
        val a = fixedA.take(1000)
        val b = fixedB.take(1000)
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i] == b[j]) dp[i+1][j+1] + 1 else max(dp[i+1][j], dp[i][j+1])
        }
        var added = 0; var removed = 0; var i = 0; var j = 0
        val out = StringBuilder()
        while (i < a.size || j < b.size) {
            if (i < a.size && j < b.size && a[i] == b[j]) {
                i++; j++
            } else if (j < b.size && (i == a.size || dp[i][j+1] > dp[i+1][j])) {
                if (out.length < 24_000) out.append("+ B:").append(j+1).append("  ").appendLine(b[j].take(400))
                j++; added++
            } else {
                if (out.length < 24_000) out.append("− A:").append(i+1).append("  ").appendLine(a[i].take(400))
                i++; removed++
            }
        }
        return buildString {
            appendLine("Dodane wiersze: $added  ·  Usunięte wiersze: $removed")
            if (added + removed == 0) appendLine("Brak zmian w porównanej treści.")
            if (fixedA.size > a.size || fixedB.size > b.size) appendLine("Uwzględniono pierwsze 1000 wierszy każdego pliku.")
            if (out.length >= 24_000) appendLine("Lista zmian skrócona.")
            append('\n').append(out)
        }.trimEnd()
    }
}
