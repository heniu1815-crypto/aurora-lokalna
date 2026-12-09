package dev.nanochat

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File

const val MAX_DOCUMENT_BYTES = 128 * 1024

data class WorkspaceFile(val name: String, val bytes: Long)
data class ToolResult(val text: String, val artifact: String? = null)

class Workspace(val root: File) : UtilityFiles {
    init { check(root.exists() || root.mkdirs()) }
    // ProjectStore can create several Workspace wrappers for one directory. Serialize on its
    // canonical path, rather than a wrapper instance, so hash-checked reviews and writes cannot race.
    private val projectLock by lazy { projectWriteLock(root) }
    private val revisionStudio by lazy { RevisionStudio(root, ::file, MAX_DOCUMENT_BYTES) }
    internal companion object {
        private val projectLocks = Array(32) { Any() }
        fun projectWriteLock(root: File) = projectLocks[(root.canonicalPath.hashCode() and Int.MAX_VALUE) % projectLocks.size]
    }

    fun compareVersions(source: String, candidate: String) = synchronized(projectLock) { revisionStudio.compare(source, candidate) }
    fun versionProposals() = synchronized(projectLock) { revisionStudio.proposals() }
    fun versionBackups() = synchronized(projectLock) { revisionStudio.backups() }
    fun applyVersion(review: RevisionReview) = synchronized(projectLock) { revisionStudio.apply(review) }
    fun undoVersion(backup: RevisionBackup) = synchronized(projectLock) { revisionStudio.undo(backup) }
    fun file(name: String): File {
        require(name.length in 1..100 && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\') && name.none { it.isISOControl() } &&
            name.substringAfterLast('.', "").lowercase() in setOf("md", "txt", "pdf", "docx", "xlsx", "csv", "png", "html")) {
            "Użyj zwykłej nazwy pliku bez folderów."
        }
        val f = File(root, name)
        require(f.canonicalFile.parentFile == root.canonicalFile) { "Plik jest poza lokalną przestrzenią roboczą." }
        return f
    }
    fun list(): List<WorkspaceFile> = root.listFiles().orEmpty()
        .filter { it.isFile && it.extension.lowercase() in setOf("md", "txt", "pdf", "docx", "xlsx", "csv", "png", "html") }
        .sortedBy { it.name }.map { WorkspaceFile(it.name, it.length()) }

    fun storeImagePng(name: String, image: android.graphics.Bitmap) {
        val target = file(name)
        require(target.extension == "png" && !target.exists())
        atomicWrite(target) { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
    }

    fun read(name: String): String {
        val f = file(name)
        require(f.extension.lowercase() in setOf("md", "txt", "csv")) { "Wczytaj tekst źródłowy, nie plik binarny." }
        require(f.length() <= MAX_DOCUMENT_BYTES) { "Dokument przekracza 128 KiB." }
        return f.readText()
    }
    fun write(name: String, content: String, overwrite: Boolean = false) = synchronized(projectLock) {
        val f = file(name)
        require(f.extension.lowercase() in setOf("md", "txt", "csv")) { "Użyj eksportu dokumentów dla tego formatu." }
        require(overwrite || !f.exists()) { "Plik już istnieje. Wybierz inną nazwę lub jawnie poproś o edycję." }
        val data = content.toByteArray()
        require(data.size <= MAX_DOCUMENT_BYTES) { "Dokument przekracza 128 KiB." }
        atomicWrite(f) { it.write(data) }
    }
    fun import(name: String, content: String): String = synchronized(projectLock) {
        file(name)
        require(file(name).extension.lowercase() in setOf("md", "txt", "csv")) { "Importuj Markdown, TXT albo CSV." }
        val base = name.substringBeforeLast('.').take(70)
        val ext = name.substringAfterLast('.')
        var candidate = name
        var n = 2
        while (file(candidate).exists()) candidate = "$base-${n++}.$ext"
        write(candidate, content)
        candidate
    }
    /** Preserve original bytes and page numbering for the explicit offer import. */
    internal fun importOfferPdf(displayName: String, input: java.io.InputStream): String = synchronized(projectLock) {
        val base = displayName.substringBeforeLast('.').take(65)
            .replace(Regex("""[^\p{L}\p{N} _.()-]"""), "_").trim().trim('.').ifBlank { "Oferta" }
        val temporary = java.nio.file.Files.createTempFile(root.toPath(), ".offer-import-", ".tmp").toFile()
        try {
            val max = 8 * 1024 * 1024
            var total = 0
            java.io.FileOutputStream(temporary).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer, 0, minOf(buffer.size, max + 1 - total))
                    if (count < 0) break
                    if (count == 0) {
                        val byte = input.read()
                        if (byte < 0) break
                        total++
                        require(total <= max) { "Limit oryginalnego PDF: 8 MiB." }
                        output.write(byte)
                    } else {
                        total += count
                        require(total <= max) { "Limit oryginalnego PDF: 8 MiB." }
                        output.write(buffer, 0, count)
                    }
                }
                output.fd.sync()
            }
            val header = temporary.inputStream().use { it.readNBytesCompat(1024).toString(Charsets.ISO_8859_1) }
            require(header.contains("%PDF-")) { "Plik nie ma nagłówka PDF." }
            for (i in 1..1000) {
                val name = if (i == 1) "$base.pdf" else "$base-$i.pdf"
                val target = file(name)
                // This entire import shares the app-private project writer lock with
                // other writes. Android app data may reject hard links.
                if (java.nio.file.Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue
                try {
                    java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                    return@synchronized name
                } catch (_: java.nio.file.FileAlreadyExistsException) { /* preserve original */ }
                catch (e: java.io.IOException) { throw IllegalStateException("Nie zapisano kopii PDF. Zachowano oryginał.", e) }
            }
            error("Za dużo plików o tej nazwie. Zmień nazwę źródła.")
        } finally { java.nio.file.Files.deleteIfExists(temporary.toPath()) }
    }

    fun render(
        name: String, format: ExportFormat, content: String, tableInput: OfficeTableInput = OfficeTableInput.AUTO,
        csvDelimiter: Char = ';', literalPdf: Boolean = false,
    ) = synchronized(projectLock) {
        val target = file(name)
        require(target.extension.equals(format.ext, true)) { "Rozszerzenie nie pasuje do formatu." }
        require(!target.exists()) { "Plik istnieje. Wybierz inną nazwę." }
        require(content.toByteArray().size <= MAX_DOCUMENT_BYTES) { "Dokument przekracza 128 KiB tekstu." }
        when (format) {
            ExportFormat.PDF -> pdf(name, content, literalPdf)
            ExportFormat.DOCX -> atomicWrite(target) { OfficeFiles.docx(it, content) }
            ExportFormat.XLSX -> {
                val encoded = java.io.ByteArrayOutputStream()
                OfficeFiles.xlsx(encoded, content, tableInput)
                val bytes = encoded.toByteArray()
                OfficeFiles.verifyXlsx(bytes.inputStream(), content, tableInput)
                atomicWrite(target) { it.write(bytes) }
            }
            ExportFormat.CSV -> atomicWrite(target) { it.write(OfficeFiles.csv(content, tableInput, csvDelimiter).toByteArray(Charsets.UTF_8)) }
            ExportFormat.HTML -> atomicWrite(target) {
                it.write(ArtifactRenderer.renderDocument(content).toByteArray(Charsets.UTF_8))
            }
            ExportFormat.MD, ExportFormat.TXT -> write(name, content)
        }
    }

    fun readArtifact(name: String): String {
        val target = file(name)
        require(target.extension.equals("html",true) && target.isFile && target.length() in 1..ArtifactRenderer.MAX_HTML_BYTES.toLong()) {
            "Artefakt nie istnieje albo jest większy niż limit podglądu."
        }
        return target.readText(Charsets.UTF_8)
    }

    fun delete(name: String) = synchronized(projectLock) {
        val target = file(name)
        require(target.isFile) { "Plik nie istnieje." }
        AtomicFile(target).delete()
        check(!target.exists()) { "Nie udało się usunąć pliku." }
    }

    override fun search(query: String): String {
        require(query.length in 2..100) { "Podaj 2–100 znaków." }
        val candidates = list().filter { it.name.substringAfterLast('.').lowercase() in setOf("txt", "md", "csv") }
        var seen = 0
        var bytes = 0L
        val found = mutableListOf<String>()
        for (f in candidates.take(250)) {
            if (f.bytes > MAX_DOCUMENT_BYTES || bytes + f.bytes > 3L * 1024 * 1024) continue
            val data = runCatching { read(f.name) }.getOrNull() ?: continue
            seen++; bytes += f.bytes
            data.lineSequence().forEachIndexed { index, line ->
                if (found.size < 50 && line.contains(query, ignoreCase = true))
                    found.add("${f.name}:${index + 1} · ${line.trim().take(240)}")
            }
            if (found.size >= 50) break
        }
        val label = "Przeszukane pliki: $seen z ${candidates.size}; trafienia: ${found.size}${if(found.size==50) " (limit)" else ""}."
        return label + "\n" + found.joinToString("\n").ifBlank { "Brak pasujących wierszy." }
    }

    override fun fingerprint(name: String): String {
        val f = file(name)
        require(f.isFile && f.length() <= 64L * 1024 * 1024) { "Plik nie jest dostępny lub przekracza 64 MB." }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { input ->
            val buffer = ByteArray(16384)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 64L * 1024 * 1024) { "Plik przekracza 64 MB." }
                digest.update(buffer, 0, n)
            }
        }
        return "${f.name} ( ${f.length()} B)\nSHA-256: ${digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }}"
    }

    fun execute(call: JSONObject): ToolResult {
        val name = call.getString("name")
        fun arg(key: String) = call.getString(key)
        return when (name) {
            "utility_catalog" -> {
                val id=call.optString("id").trim()
                if(id.isBlank()) ToolResult(GeneralTools.catalog.joinToString("\n") { "${it.id}: ${it.title}" })
                else {
                    val tool=GeneralTools.tool(id) ?: error("Nieznany identyfikator narzędzia.")
                    ToolResult("${tool.id}: ${tool.hint}\nPrzykład wejścia:\n${tool.example}")
                }
            }
            "utility" -> {
                val result=GeneralTools.execute(arg("id"),arg("input"),this)
                val tail=if(result.length>3990) "\n[Wynik skrócono; pełny wynik uzyskasz w panelu Narzędzia ogólne.]" else ""
                ToolResult(result.take(3990)+tail)
            }
            "list_files" -> ToolResult(list().joinToString("\n") { "${it.name} (${it.bytes} bytes)" }.take(4000).ifBlank { "Brak plików." })
            "read_file" -> {
                val text = read(arg("path"))
                val offset = call.optInt("offset", 0)
                require(offset in 0..text.length) { "Przesunięcie jest poza dokumentem." }
                val end = (offset + 3000).coerceAtMost(text.length)
                ToolResult("${arg("path")} znaki $offset…$end z ${text.length}:\n${text.substring(offset, end)}" +
                    if (end < text.length) "\nNastępny fragment od offset=$end." else "")
            }
            "write_file" -> { write(arg("path"), arg("content")); ToolResult("Utworzono ${arg("path")}", arg("path")) }
            "append_file" -> proposedRevision(arg("path")) { source ->
                RevisionProposal.append(source, arg("content"), MAX_DOCUMENT_BYTES)
            }
            "edit_file" -> proposedRevision(arg("path")) { source ->
                RevisionProposal.replace(source, arg("old_text"), arg("new_text"), MAX_DOCUMENT_BYTES)
            }
            "create_pdf" -> {
                val path = arg("path"); val source = arg("source")
                pdf(path, read(source)); ToolResult("Utworzono $path z $source", path)
            }
            "create_docx", "create_xlsx", "create_csv" -> {
                val path = arg("path"); val source = arg("source")
                val format = when (name) {
                    "create_docx" -> ExportFormat.DOCX
                    "create_xlsx" -> ExportFormat.XLSX
                    else -> ExportFormat.CSV
                }
                render(path, format, read(source), if (source.endsWith(".csv",true)) OfficeTableInput.CSV else OfficeTableInput.AUTO)
                ToolResult("Zapisano $path z $source", path)
            }
            else -> error("Nieznane narzędzie: $name")
        }
    }

    private fun proposedRevision(path: String, prepare: (ByteArray) -> RevisionProposal): ToolResult = synchronized(projectLock) {
        val original = file(path)
        require(original.isFile && !java.nio.file.Files.isSymbolicLink(original.toPath()) && original.extension.lowercase() in setOf("md", "txt", "csv")) {
            "Wskaż istniejący tekst źródłowy (Markdown, TXT albo CSV)."
        }
        // Read a bounded byte snapshot, preserving BOM and line endings for the receipt.
        val source = original.inputStream().use { it.readNBytesCompat(MAX_DOCUMENT_BYTES + 1) }
        val revision = prepare(source)
        val base = path.substringBeforeLast('.').take(52)
        val ext = original.extension
        val candidate = "$base-propozycja-${java.util.UUID.randomUUID().toString().take(8)}.$ext"
        write(candidate, revision.content) // no-overwrite write to a new file, never to the source
        try {
            revisionStudio.record(RevisionReceipt(path, candidate, revision.sourceSha256,
                revision.proposalSha256, System.currentTimeMillis()))
        } catch (e: Exception) {
            // A standalone comparison remains useful, but without an app-owned receipt it cannot be applied.
            return@synchronized ToolResult(revision.receipt(path, candidate) +
                "\nNie udało się zapisać lokalnego potwierdzenia. Studio umożliwi wyłącznie porównanie.", candidate)
        }
        ToolResult(revision.receipt(path, candidate) +
            "\nPrzejrzyj i ewentualnie zaakceptuj w Biblioteka → Studio wersji.", candidate)
    }

    // Android API 26 support: InputStream.readNBytes(int) is not available on all devices.
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val buffer = ByteArray(limit)
        var used = 0
        while (used < limit) {
            val next = read(buffer, used, limit - used)
            if (next < 0) break
            used += next
        }
        return buffer.copyOf(used)
    }

    /** Native text PDF with line-aware pagination; no web service, HTML engine, or extra library. */
    fun pdf(name: String, markdown: String, literal: Boolean = false) {
        val f = file(name)
        require(f.extension.lowercase() == "pdf") { "Nazwa PDF musi kończyć się na .pdf." }
        require(!f.exists()) { "PDF już istnieje. Podaj inną nazwę." }
        require(markdown.toByteArray().size <= MAX_DOCUMENT_BYTES) { "Dokument przekracza 128 KiB." }
        val report = PdfReportContent.prepare(markdown, literal)
        val text = SpannableString(report.text)
        report.headings.forEach { heading ->
            val size = when (heading.level) { 1 -> 1.65f; 2 -> 1.30f; else -> 1.12f }
            text.setSpan(RelativeSizeSpan(size), heading.start, heading.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), heading.start, heading.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(ForegroundColorSpan(Color.rgb(22, 43, 74)), heading.start, heading.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val paint = TextPaint().apply { color = Color.BLACK; textSize = 12f; isAntiAlias = true }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 499)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(3f, 1f).setIncludePad(false).build()
        val keepTogether = report.headings.mapNotNull { heading ->
            val first = layout.getLineForOffset(heading.start)
            val nextContent = report.text.indexOfFirstAfter(heading.end) { !it.isWhitespace() }
            val last = layout.getLineForOffset(if (nextContent == -1) heading.end - 1 else nextContent)
            if (layout.getLineBottom(last) - layout.getLineTop(first) <= 730) first to last else null
        }
        val doc = PdfDocument()
        try {
            var line = 0
            var pageNumber = 1
            while (line < layout.lineCount) {
                val startY = layout.getLineTop(line)
                var end = line + 1
                while (end < layout.lineCount && layout.getLineBottom(end) - startY <= 730) end++
                // Keep a heading with its first body line when it fits together on the next page.
                if (end < layout.lineCount) {
                    keepTogether.firstOrNull { (first, last) -> first > line && first < end && last >= end }
                        ?.let { end = it.first }
                }
                val height = layout.getLineBottom(end - 1) - startY
                val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
                page.canvas.save()
                page.canvas.translate(48f, 48f)
                page.canvas.clipRect(0, 0, 499, height)
                page.canvas.translate(0f, -startY.toFloat())
                layout.draw(page.canvas)
                page.canvas.restore()
                if (!literal) page.canvas.drawText("$pageNumber", 290f, 818f, paint)
                doc.finishPage(page)
                line = end; pageNumber++
            }
            atomicWrite(f) { doc.writeTo(it) }
        } finally { doc.close() }
    }

    private inline fun String.indexOfFirstAfter(start: Int, predicate: (Char) -> Boolean): Int {
        for (i in start until length) if (predicate(this[i])) return i
        return -1
    }

    private fun atomicWrite(f: File, write: (java.io.OutputStream) -> Unit) {
        val atomic = AtomicFile(f); val stream = atomic.startWrite()
        try { write(stream); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }
}
