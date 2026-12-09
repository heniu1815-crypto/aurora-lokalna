package dev.nanochat

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Xml
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt

internal class ProDocuments(context: Context, projectId: String = ProjectStore.DEFAULT) {
    private val scopeId = projectId.also { require(it.matches(Regex("[a-zA-Z0-9_-]{1,80}"))) }
    private val treeKey = "tree:$scopeId"
    private val nameKey = "name:$scopeId"
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver
    private val prefs = this.context.getSharedPreferences("pro-docs", Context.MODE_PRIVATE)
    private val index = AtomicFile(File(this.context.noBackupFilesDir, "pro-folder-index-v1-$scopeId.json"))

    fun displayName(uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment?.substringAfterLast('/')?.take(160)?.safeName() ?: "plik"
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.take(160)?.safeName() else null
            }
        }.getOrNull()?.ifBlank { "plik" } ?: "plik"
    }

    private fun String.safeName() = replace(Regex("[\\p{Cntrl}/\\\\]"), "_")

    suspend fun extract(uri: Uri): ProDocument = withContext(Dispatchers.IO) { read(uri, 12, 12, false) }

    private suspend fun read(
        uri: Uri,
        pageLimit: Int,
        ocrLimit: Int,
        forceOcr: Boolean,
        suppliedName: String? = null,
        onOcr: () -> Unit = {},
    ): ProDocument {
        require(uri.scheme == "content" || uri.scheme == "file") { "Wybierz plik z telefonu." }
        if (uri.scheme == "file") localFile(uri)
        val name = suppliedName ?: displayName(uri)
        val mime = if (uri.scheme == "content") resolver.getType(uri).orEmpty().lowercase(Locale.ROOT) else ""
        val suffix = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            mime == "application/pdf" || suffix == "pdf" -> readPdf(uri, name, pageLimit, ocrLimit, forceOcr, onOcr)
            mime.startsWith("image/") || suffix in imageSuffixes -> {
                require(ocrLimit > 0) { "Limit skanów w tym zadaniu." }
                onOcr()
                val bitmap = readBitmap(uri)
                val page = try { runOcr(bitmap, null) } finally { bitmap.recycle() }
                limitDocument(name, listOf(page))
            }
            mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" || suffix == "docx" -> {
                val text = withTempCopy(uri) { readDocx(it) }
                limitDocument(name, listOf(ProPage(null, text.lines().map(::ProLine))))
            }
            mime.startsWith("text/") || suffix in textSuffixes -> {
                val bytes = open(uri).use { it.readBounded(512 * 1024) }
                val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                require(!text.contains('\u0000')) { "Plik tekstowy musi być zakodowany w UTF-8." }
                limitDocument(name, listOf(ProPage(null, text.lines().map(::ProLine))))
            }
            else -> error("Obsługiwane formaty: zdjęcia, PDF, DOCX, TXT, MD, CSV i TSV.")
        }
    }

    private suspend fun readPdf(
        uri: Uri, name: String, pageLimit: Int, ocrLimit: Int, forceOcr: Boolean, onOcr: () -> Unit,
    ): ProDocument {
        // Copy to an app-private, size-bounded seekable file regardless of document provider.
        return withTempCopy(uri) { temp ->
            val descriptor = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try { PdfRenderer(descriptor) } catch (e: Exception) { descriptor.close(); throw e }
            renderer.use { pdf ->
                val pages = ArrayList<ProPage>()
                val count = minOf(pdf.pageCount, pageLimit)
                var skipped = 0
                var usedOcr = 0
                for (i in 0 until count) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    pdf.openPage(i).use { page ->
                        val embedded = if (!forceOcr && Build.VERSION.SDK_INT >= 35)
                            page.textContents.flatMap { it.text.lines() }.filter { it.isNotBlank() } else emptyList()
                        if (embedded.isNotEmpty()) pages += ProPage(i + 1, embedded.map(::ProLine))
                        else if (usedOcr < ocrLimit) {
                            usedOcr++
                            onOcr()
                            val scale = 2000f / max(page.width, page.height).coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap((page.width * scale).roundToInt().coerceAtLeast(1),
                                (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                pages += runOcr(bitmap, i + 1)
                            } finally { bitmap.recycle() }
                        } else skipped++
                    }
                }
                val limitation = listOfNotNull(
                    if (pdf.pageCount > count) "Uwzględniono pierwsze $count z ${pdf.pageCount} stron PDF." else null,
                    if (skipped > 0) "Pominięto $skipped stron bez tekstu z powodu limitu OCR." else null,
                ).joinToString(" ").ifBlank { null }
                limitDocument(name, pages, limitation)
            }
        }
    }

    suspend fun extractTable(uri: Uri): ProDocument = withContext(Dispatchers.IO) { read(uri, 12, 12, true) }

    private fun limitDocument(name: String, pages: List<ProPage>, note: String? = null): ProDocument {
        var remain = PRO_DOC_MAX_TEXT - 1200
        var tooLong = false
        val bounded = pages.map { page ->
            val lines = mutableListOf<ProLine>()
            for (line in page.lines) {
                val len = line.text.length + line.uncertain.sumOf { it.length + 2 } + 25
                if (remain - len < 0) {
                    if (remain > 500) lines += line.copy(text = line.text.take(remain - 100), uncertain = emptyList())
                    remain = 0; tooLong = true; break
                }
                remain -= len
                lines += line
            }
            page.copy(lines = lines)
        }
        require(bounded.any { p -> p.lines.any { it.text.isNotBlank() } }) { "Nie znaleziono czytelnego tekstu w pliku „$name”." }
        return ProDocument(name, bounded, listOfNotNull(note, if (tooLong) "Tekst skrócono do limitu importu." else null)
            .joinToString(" ").ifBlank { null })
    }

    private fun runOcr(bitmap: Bitmap, page: Int?): ProPage {
        val scanner = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val result = Tasks.await(scanner.process(InputImage.fromBitmap(bitmap, 0)), 30, TimeUnit.SECONDS)
            val lines = ArrayList<ProLine>()
            val words = ArrayList<ProWord>()
            for (block in result.textBlocks) for (line in block.lines) {
                val flagged = ArrayList<String>()
                for (element in line.elements) {
                    val confidence = element.confidence
                    val text = element.text
                    if (confidence in 0f..<0.72f) flagged += text
                    element.boundingBox?.let {
                        words += ProWord(text, it.left, it.right, it.top, it.bottom, confidence)
                    }
                }
                lines += ProLine(line.text, flagged)
            }
            return ProPage(page, lines, words, ocr = true)
        } finally { scanner.close() }
    }

    private fun readBitmap(uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = if (uri.scheme == "file") ImageDecoder.createSource(localFile(uri))
                else ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                val side = max(info.size.width, info.size.height).coerceAtLeast(1)
                require(side < 40_000) { "Zbyt duże zdjęcie." }
                if (side > 2000) decoder.setTargetSize((info.size.width * 2000L / side).toInt().coerceAtLeast(1),
                    (info.size.height * 2000L / side).toInt().coerceAtLeast(1))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        val side = max(bounds.outWidth, bounds.outHeight)
        require(side in 1..40_000) { "Nieobsługiwane lub zbyt duże zdjęcie." }
        var factor = 1
        while (side / factor > 2200) factor *= 2
        return open(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = factor }) }
            ?: error("Nie udało się otworzyć zdjęcia.")
    }

    private fun localFile(uri: Uri): File {
        val file = File(uri.path ?: error("Brak ścieżki.")).canonicalFile
        val workspace = ProjectStore(context.filesDir).workspace(scopeId)
        require(file == workspace.file(file.name).canonicalFile) { "Plik jest spoza przestrzeni roboczej bieżącego projektu." }
        return file
    }

    private fun open(uri: Uri): InputStream = if (uri.scheme == "file") localFile(uri).inputStream()
        else resolver.openInputStream(uri) ?: error("Nie można odczytać pliku.")

    private suspend fun <T> withTempCopy(uri: Uri, use: suspend (File) -> T): T {
        val temp = File.createTempFile("aurora-doc-", ".tmp", context.cacheDir)
        try {
            open(uri).use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        require(total <= 32 * 1024 * 1024) { "Limit pliku: 32 MiB." }
                        output.write(buffer, 0, size)
                    }
                }
            }
            return use(temp)
        } finally { temp.delete() }
    }

    private fun InputStream.readBounded(maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            require(out.size() + n <= maxBytes) { "Plik jest zbyt duży do lokalnego odczytu." }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun readDocx(file: File): String {
        val raw = ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml") ?: error("Plik nie jest dokumentem DOCX.")
            require(entry.size in 1..2L * 1024 * 1024) { "Dokument DOCX jest za duży." }
            zip.getInputStream(entry).use { it.readBounded(2 * 1024 * 1024) }
        }
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(raw.inputStream(), null)
        var inText = false
        val out = StringBuilder()
        while (parser.eventType != XmlPullParser.END_DOCUMENT && out.length < PRO_DOC_MAX_TEXT) {
            when {
                parser.eventType == XmlPullParser.START_TAG && parser.namespace in wordNamespaces -> when (parser.name) {
                    "t" -> inText = true
                    "br", "cr" -> out.append('\n')
                    "tab" -> out.append('\t')
                }
                parser.eventType == XmlPullParser.END_TAG && parser.namespace in wordNamespaces -> when (parser.name) {
                    "t" -> inText = false
                    "p" -> out.append('\n')
                }
                parser.eventType == XmlPullParser.TEXT && inText -> out.append(parser.text)
            }
            parser.next()
        }
        return out.toString()
    }

    data class SavedFolder(val uri: Uri, val name: String)
    fun folder(): SavedFolder? {
        val raw = prefs.getString(treeKey, null) ?: return null
        return SavedFolder(Uri.parse(raw), prefs.getString(nameKey, "Wybrany folder") ?: "Wybrany folder")
    }

    fun selectFolder(uri: Uri) = synchronized(folderLock) {
        require(DocumentsContract.isTreeUri(uri)) { "Wybierz folder Androida." }
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val old = folder()
        if (old?.uri == uri) return@synchronized
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        check(prefs.edit().putString(treeKey, uri.toString()).putString(nameKey, displayName(document)).commit())
        index.delete()
        old?.uri?.let(::releaseIfUnused)
        Unit
    }

    fun forgetFolder() = synchronized(folderLock) {
        val old = folder() ?: return@synchronized
        check(prefs.edit().remove(treeKey).remove(nameKey).commit())
        index.delete()
        releaseIfUnused(old.uri)
    }

    private fun releaseIfUnused(uri: Uri) {
        if (prefs.all.none { (key, value) -> key.startsWith("tree:") && value == uri.toString() }) {
            runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    private data class Source(val uri: Uri, val path: String, val size: Long, val mime: String)
    private data class Listing(val files: List<Source>, val limited: Boolean)
    private fun listTree(root: Uri): Listing {
        val dirs = ArrayDeque<Pair<String, String>>().apply { add(DocumentsContract.getTreeDocumentId(root) to "") }
        val files = mutableListOf<Source>()
        val seen = HashSet<String>()
        var limited = false
        var visited = 0
        while (dirs.isNotEmpty() && seen.size < 60 && files.size < 80 && visited < 500) {
            val (documentId, path) = dirs.removeFirst()
            if (!seen.add(documentId)) continue
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(root, documentId)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
            val cursor = resolver.query(uri, columns, null, null, null) ?: error("Nie udało się otworzyć wybranego folderu.")
            cursor.use {
                while (it.moveToNext()) {
                    if (files.size >= 80 || visited++ >= 500) { limited = true; break }
                    val id = it.getString(0) ?: continue
                    val name = (it.getString(1) ?: continue).take(100).safeName()
                    val child = path + name
                    val mime = it.getString(2).orEmpty()
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (path.count { c -> c == '/' } < 4) dirs.add(id to "$child/") else limited = true
                    } else if (name.substringAfterLast('.', "").lowercase(Locale.ROOT) in supportedSuffixes ||
                        mime.startsWith("text/") || mime.startsWith("image/") || mime == "application/pdf") {
                        files.add(Source(DocumentsContract.buildDocumentUriUsingTree(root, id), child,
                            if (it.isNull(3)) -1 else it.getLong(3), mime))
                    }
                }
            }
        }
        return Listing(files, limited || dirs.isNotEmpty())
    }

    suspend fun rebuildIndex(onProgress: suspend (Int, Int) -> Unit = { _, _ -> }): String = withContext(Dispatchers.IO) {
        val selected = folder() ?: error("Najpierw wybierz folder.")
        val listing = listTree(selected.uri)
        val files = listing.files
        val matches = JSONArray()
        var indexed = 0
        var clipped = listing.limited
        var scanBudget = 10
        var partial = 0
        for ((i, file) in files.withIndex()) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            onProgress(i + 1, files.size)
            if (matches.length() >= 5400) { clipped = true; break }
            val shortName = file.path.substringAfterLast('/')
            val isImage = file.mime.startsWith("image/") || shortName.substringAfterLast('.').lowercase(Locale.ROOT) in imageSuffixes
            if (file.size > 32L * 1024 * 1024 || (isImage && scanBudget == 0)) continue
            val doc = try {
                read(file.uri, 7, scanBudget.coerceAtMost(2), false, shortName) { scanBudget-- }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { continue }
            if (doc.limitation != null) partial++
            var consumed = 0
            for (page in doc.pages) for ((line, record) in page.lines.withIndex()) {
                if (record.text.isBlank()) continue
                for (snippet in record.text.chunked(230)) {
                    if (matches.length() >= 5400 || consumed >= 240) { clipped = true; break }
                    matches.put(JSONObject().put("f", file.path).put("p", page.number ?: 0)
                        .put("l", line + 1).put("q", snippet.trim()).put("ocr", page.ocr))
                    consumed++
                }
            }
            indexed++
        }
        val result = "Odczytane pliki: $indexed z ${files.size}. Fragmenty do wyszukania: ${matches.length()}." +
            (if (partial > 0) " Pliki odczytane częściowo: $partial." else "") +
            (if (clipped) " Osiągnięto limity indeksowania." else "")
        val json = JSONObject().put("tree", selected.uri.toString()).put("info", result).put("matches", matches)
        synchronized(folderLock) {
            check(folder()?.uri == selected.uri) { "W trakcie zmieniono wybrany folder." }
            val stream = index.startWrite()
            try {
                stream.write(json.toString().toByteArray(Charsets.UTF_8)); index.finishWrite(stream)
            } catch (e: Exception) { index.failWrite(stream); throw e }
        }
        result
    }

    suspend fun searchSaved(query: String): String = withContext(Dispatchers.IO) {
        val selected = folderForSearch()
        val hits = searchIndexed(query, selected)
        if (hits.isEmpty()) "Nie znaleziono pasujących fragmentów w folderze „${selected.name}”."
        else hits.joinToString("\n\n", prefix = "Pasujące fragmenty z indeksu „${selected.name}”:\n\n") { it.display() }
    }

    /** Evidence records are read only from the indexed folder assigned to this project's scope. */
    suspend fun searchEvidence(query: String): List<ProCitation> = withContext(Dispatchers.IO) {
        searchIndexed(query, folderForSearch())
    }

    suspend fun answerFromEvidence(
        question: String,
        localModel: (suspend (question: String, data: String) -> String)? = null,
    ): String {
        val prompt = question.trim()
        require(prompt.length in 2..EvidenceAnswer.MAX_QUESTION) { "Pytanie powinno mieć od 2 do 180 znaków." }
        val (selected, sources) = withContext(Dispatchers.IO) {
            val scopedFolder = folderForSearch()
            scopedFolder to EvidenceAnswer.sources(searchIndexed(prompt, scopedFolder))
        }
        val output = if (localModel != null && sources.isNotEmpty()) {
            try { localModel(prompt, EvidenceAnswer.modelData(prompt, sources)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        } else null
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val stillSelected = withContext(Dispatchers.IO) { folderForSearch().uri }
        check(stillSelected == selected.uri) { "Folder projektu się zmienił. Zadaj pytanie ponownie." }
        return EvidenceAnswer.render(sources, output)
    }

    private fun folderForSearch(): SavedFolder {
        val selected = folder() ?: error("Wybierz folder tego projektu w Dokumenty → Folder i zbuduj indeks.")
        require(resolver.persistedUriPermissions.any { it.uri == selected.uri && it.isReadPermission }) {
            "Aurora straciła dostęp do folderu. Wybierz folder ponownie w Dokumenty → Folder."
        }
        return selected
    }

    private suspend fun searchIndexed(query: String, selected: SavedFolder): List<ProCitation> {
        require(query.trim().length in 2..EvidenceAnswer.MAX_QUESTION) { "Wpisz od 2 do 180 znaków." }
        val json = try { index.openRead().use { JSONObject(it.readBounded(8 * 1024 * 1024).toString(Charsets.UTF_8)) } }
        catch (_: Exception) { error("Najpierw zbuduj indeks w panelu Dokumenty → Folder.") }
        require(json.optString("tree") == selected.uri.toString()) { "Odśwież indeks dla wybranego folderu." }
        val keys = ProDocumentAlgorithms.keywords(query)
        val queryVector = TinyPolishEmbedding.vector(context, query)
        require(keys.isNotEmpty() || queryVector != null) { "Podaj słowa kluczowe, np. „instrukcja drukarki”." }
        val results = ArrayList<Pair<Float, ProCitation>>()
        val array = json.getJSONArray("matches")
        for (i in 0 until array.length()) {
            if (i % 40 == 0) kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val m = array.getJSONObject(i)
            val file = m.getString("f")
            val quote = m.getString("q")
            val lexical = ProDocumentAlgorithms.lexicalScore(keys, ProDocumentAlgorithms.keywords(quote), ProDocumentAlgorithms.keywords(file))
            val sem = if (queryVector != null) TinyPolishEmbedding.vector(context, quote)?.let { target ->
                target.indices.sumOf { (target[it] * queryVector[it]).toDouble() }.toFloat()
            } ?: 0f else 0f
            if (lexical > .12f || sem >= .54f) {
                val score = lexical * .85f + if (sem > 0f) sem * .35f else 0f
                results += score to ProCitation(file, m.getInt("p").takeIf { it > 0 }, m.getInt("l"), quote,
                    if (m.has("ocr")) m.optBoolean("ocr") else null)
            }
        }
        val used = HashMap<String, Int>()
        return results.sortedByDescending { it.first }.asSequence().map { it.second }
            .distinctBy { Triple(it.file, it.page, it.line) }
            .filter { citation -> used.merge(citation.file, 1, Int::plus)!! <= 3 }
            .take(10)
            .toList()
    }

    suspend fun compare(first: Uri, second: Uri): String = withContext(Dispatchers.IO) {
        val a = read(first, 12, 6, false)
        val b = read(second, 12, 6, false)
        "A: ${a.name}\nB: ${b.name}\n\n" + ProDocumentAlgorithms.diff(
            a.copy(limitation = null).plainText(), b.copy(limitation = null).plainText()) +
            listOfNotNull(a.limitation?.let { "A: $it" }, b.limitation?.let { "B: $it" }).joinToString("\n", prefix = "\n\n").trimEnd()
    }

    suspend fun batch(uris: List<Uri>, onProgress: suspend (Int, Int) -> Unit = { _, _ -> }): String = withContext(Dispatchers.IO) {
        require(uris.isNotEmpty()) { "Wybierz pliki do opracowania." }
        val picked = uris.distinct().take(20)
        buildString {
            appendLine("# Zestawienie plików")
            appendLine("Dokumenty: ${picked.size}. Fragmenty pochodzą bezpośrednio z plików.")
            if (uris.distinct().size > picked.size) appendLine("Ujęto pierwsze 20 wybranych plików.")
            for ((i, uri) in picked.withIndex()) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val name = displayName(uri)
                onProgress(i + 1, picked.size)
                appendLine("\n## ${i+1}. $name")
                try {
                    val doc = read(uri, 8, 3, false, name)
                    val references = doc.pages.flatMap { page ->
                        page.lines.mapIndexedNotNull { line, record ->
                            if (record.text.isBlank()) null else ProCitation(name, page.number, line + 1, record.text.take(160))
                        }.take(2)
                    }.take(6)
                    appendLine("Wiersze tekstu: ${doc.pages.sumOf { it.lines.count { line -> line.text.isNotBlank() } }}.")
                    references.forEach { appendLine("- ${it.display()}") }
                    doc.limitation?.let { appendLine("Ograniczenie: $it") }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { appendLine("Pominięto: ${e.message?.take(160) ?: "odczyt niemożliwy"}.") }
            }
        }
    }

    private companion object {
        val folderLock = Any()
        val imageSuffixes = setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "bmp", "gif")
        val textSuffixes = setOf("txt", "md", "csv", "tsv", "log")
        val supportedSuffixes = imageSuffixes + textSuffixes + setOf("pdf", "docx")
        val wordNamespaces = setOf("http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "http://purl.oclc.org/ooxml/wordprocessingml/main")
    }
}
