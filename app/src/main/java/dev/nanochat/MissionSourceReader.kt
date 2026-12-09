package dev.nanochat

import android.annotation.TargetApi
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Locale

/** Reads only a named project file. Limits apply before materializing extracts in the mission. */
internal object MissionSourceReader {
    private const val TEXT_BYTES = 128 * 1024
    private const val PDF_BYTES = 8 * 1024 * 1024
    private const val PDF_PAGES = 16
    private const val EXCERPT_CHARS = 540
    private const val SOURCE_CHARS = 9_000
    private const val SOURCE_EXCERPTS = 200
    private const val MAX_GAPS = 12
    private val extensions = setOf("txt", "md", "csv", "pdf")

    fun read(root: File, name: String): OfferSource {
        val ext = extension(name)
        require(name.length in 1..100 && name.none { it == '/' || it == '\\' || it.isISOControl() || unsafeCharacter(it) } && ext in extensions) {
            "Wybierz pojedynczy plik TXT, MD, CSV lub PDF z projektu."
        }
        val result = Extract(name)
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) {
            return result.fail("Nie można odczytać folderu tego projektu.")
        }
        val file = File(root.canonicalFile, name)
        val fd = try {
            // O_NOFOLLOW forbids in-project as well as external symlinks. O_NONBLOCK prevents
            // accidentally waiting for a named pipe before the regular-file check on the FD.
            Os.open(file.absolutePath, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
        } catch (_: ErrnoException) {
            return result.fail("Plik nie jest dostępny jako zwykły plik lokalny projektu.")
        }
        try {
            val stat = Os.fstat(fd)
            if (!OsConstants.S_ISREG(stat.st_mode)) return result.fail("Źródło nie jest zwykłym plikiem projektu.")
            val limit = if (ext == "pdf") PDF_BYTES else TEXT_BYTES
            if (stat.st_size <= 0L) return result.fail("Źródło jest puste.")
            if (stat.st_size > limit.toLong()) return result.fail(
                if (ext == "pdf") "Nie odczytano PDF: przekracza limit 8 MiB."
                else "Nie odczytano tekstu: przekracza limit 128 KiB."
            )
            if (ext == "pdf") {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM)
                    return result.fail("Odczyt warstwy tekstowej PDF wymaga Androida 15 lub nowszego. Użyj TXT, MD lub CSV.")
                return readPdf(fd, result)
            }
            val out = ByteArrayOutputStream(minOf(stat.st_size.toInt(), 8 * 1024))
            ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd)).use { input ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > limit) return result.fail("Plik urósł podczas odczytu. Przekroczono limit 128 KiB.")
                    out.write(buffer, 0, count)
                }
            }
            return text(name, out.toByteArray())
        } catch (_: IOException) {
            return result.fail("Nie udało się dokończyć lokalnego odczytu.")
        } catch (_: ErrnoException) {
            return result.fail("Nie udało się dokończyć lokalnego odczytu.")
        } finally {
            try { Os.close(fd) } catch (_: ErrnoException) { /* Original result is authoritative. */ }
        }
    }

    /** Pure adapter, also used by the JVM simulations without Android file or PDF APIs. */
    internal fun text(name: String, bytes: ByteArray): OfferSource {
        val result = Extract(name)
        if (bytes.size > TEXT_BYTES) return result.fail("Nie odczytano tekstu: przekracza limit 128 KiB.")
        val decoded = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: CharacterCodingException) {
            return result.fail("Nie odczytano tekstu: nie jest poprawnym UTF-8. Zapisz plik w UTF-8 i dodaj go ponownie.")
        }
        val lines = decoded.lines().mapIndexedNotNull { i, line ->
            line.takeUnless { it.isBlank() }?.let { PhysicalLine(i + 1, it) }
        }
        if (extension(name) == "csv") {
            if (projectCsv(decoded, lines, result)) return result.done()
            result.gap("Niejednoznaczny układ CSV. Zachowano surowe wiersze jako zapis źródłowy, bez interpretacji pól.")
        }
        // Raw CSV is not passed as named fields: a colon inside a quoted cell is data.
        val rawCsv = extension(name) == "csv"
        for (line in lines) {
            if (result.full) { result.limit(); break }
            result.add("wiersz ${line.number}", if (rawCsv) "| ${line.text}" else line.text)
        }
        return result.done()
    }

    private data class PhysicalLine(val number: Int, val text: String)

    private fun projectCsv(decoded: String, lines: List<PhysicalLine>, out: Extract): Boolean {
        if (lines.size !in 2..201 || lines.any { line -> line.text.any(::unsafeCharacter) }) return false
        if (lines.zipWithNext().any { (a, b) -> b.number != a.number + 1 }) return false
        if (lines.any { (_, raw) ->
                // Balance of literal double-quote bytes within each physical line is necessary,
                // but office parser below still validates field-level quoting and delimiters.
                raw.count { it == '"' } % 2 != 0
            }) return false
        // Explicit pipe-separated key/value lines. No quoting or guessing a dialect here.
        if (lines.all { line -> line.text.count { it == '|' } == 1 && '"' !in line.text }) {
            val pipe = lines.map { it.text.substringBefore('|').trim() to it.text.substringAfter('|').trim() }
            val header = pipe.firstOrNull()?.let { isPairHeader(it.first, it.second) } == true
            val data = if (header) pipe.drop(1) else pipe
            if (namedFields(data)) {
                data.forEachIndexed { index, (key, value) ->
                    out.add("wiersz ${lines[index + if (header) 1 else 0].number}", "$key: $value")
                }
                return true
            }
        }
        val records = try { OfficeFiles.rows(decoded, input = OfficeTableInput.CSV) }
        catch (_: RuntimeException) { return false }
        if (records.size != lines.size || records.first().size < 2) return false
        val pairs = records.first().size == 2 && isPairHeader(records.first()[0], records.first()[1])
        if (pairs) {
            val data = records.drop(1).map { it[0].trim() to it[1].trim() }
            if (!namedFields(data)) return false
            data.forEachIndexed { index, (key, value) -> out.add("wiersz ${lines[index + 1].number}", "$key: $value") }
            return true
        }
        if (records.size != 2) return false
        val data = records[0].zip(records[1]).map { (key, value) -> key.trim() to value.trim() }
        if (!namedFields(data)) return false
        data.forEach { (key, value) -> out.add("wiersze ${lines[0].number} i ${lines[1].number}", "$key: $value") }
        return true
    }

    private fun namedFields(data: List<Pair<String, String>>): Boolean =
        data.isNotEmpty() && data.all { (key, _) ->
            key.length in 1..65 && key.any(Char::isLetter) && ':' !in key && key.none(::unsafeCharacter)
        } && data.map { (key, _) -> key.lowercase(Locale.ROOT) }.distinct().size == data.size

    private fun isPairHeader(key: String, value: String): Boolean =
        key.trim().lowercase(Locale.ROOT) in setOf("pole", "cecha", "parametr", "field", "label", "klucz")
            && value.trim().lowercase(Locale.ROOT) in setOf("wartość", "wartosc", "value")

    @TargetApi(35)
    private fun readPdf(fd: FileDescriptor, out: Extract): OfferSource {
        val descriptor = ParcelFileDescriptor.dup(fd)
        val renderer = try { PdfRenderer(descriptor) }
        catch (_: SecurityException) {
            descriptor.close()
            return out.fail("PDF jest chroniony. Nie odczytano jego treści.")
        } catch (_: IllegalArgumentException) {
            descriptor.close()
            return out.fail("Nie znaleziono obsługiwanej struktury PDF.")
        } catch (_: IOException) {
            descriptor.close()
            return out.fail("Nie udało się otworzyć PDF do odczytu tekstu.")
        }
        renderer.use { pdf ->
            val pages = pdf.pageCount
            for (index in 0 until minOf(pages, PDF_PAGES)) {
                if (out.full) { out.limit(); break }
                val location = "strona ${index + 1}"
                try {
                    pdf.openPage(index).use { page ->
                        var found = false
                        for (block in page.textContents) {
                            for (line in block.text.lineSequence()) {
                                if (line.isBlank()) continue
                                found = true
                                if (out.full) { out.limit(); break }
                                out.add(location, line)
                            }
                            if (out.full) { out.limit(); break }
                        }
                        if (!found) out.gap("Brak dostępnej warstwy tekstowej: $location (możliwy skan; nie wykonano OCR).")
                        // Some platform implementations report only image metadata. Empty
                        // results must not be presented as a verified absence of raster data.
                        else if (page.imageContents.isNotEmpty()) out.gap(
                            "Odczytano tylko tekst: $location zawiera też obrazy; nie wykonano OCR."
                        )
                    }
                } catch (_: RuntimeException) {
                    out.gap("Nie udało się odczytać warstwy tekstowej: $location.")
                }
            }
            if (pages > PDF_PAGES) out.gap("Nie odczytano stron ${PDF_PAGES + 1}–$pages: limit $PDF_PAGES stron PDF.")
        }
        return out.done()
    }

    private class Extract(private val name: String) {
        private val excerpts = mutableListOf<OfferExcerpt>()
        private val gaps = linkedSetOf<String>()
        private var chars = 0
        private var moreGaps = false
        private var limitHit = false
        val full get() = limitHit || excerpts.size >= SOURCE_EXCERPTS || chars >= SOURCE_CHARS
        fun limit() {
            limitHit = true
            gap("Nie odczytano reszty treści: limit 9000 znaków lub 200 wyciągów.")
        }
        fun gap(note: String) {
            if (note in gaps) return
            if (gaps.size < MAX_GAPS) gaps.add(note) else moreGaps = true
        }
        fun add(location: String, raw: String) {
            // Never quote a clipped field: a truncated amount may still look valid.
            if (full) { limit(); return }
            if (raw.any(::unsafeCharacter)) {
                gap("Pominięto fragment ze znakami sterującymi: $location.")
                return
            }
            val value = raw.trim()
            if (value.isBlank()) return
            if (value.length > EXCERPT_CHARS) {
                gap("Pominięto fragment dłuższy niż $EXCERPT_CHARS znaków: $location.")
                return
            }
            if (chars + value.length > SOURCE_CHARS) { limit(); return }
            excerpts.add(OfferExcerpt(location, value))
            chars += value.length
        }
        fun fail(note: String): OfferSource { gap(note); return done() }
        fun done(): OfferSource {
            if (excerpts.isEmpty() && gaps.isEmpty()) gap("Brak czytelnej treści w źródle.")
            return OfferSource(name, excerpts.toList(), gaps.toList() +
                if (moreGaps) listOf("Lista braków skrócona; nie odczytano wszystkich fragmentów.") else emptyList())
        }
    }

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    private fun unsafeCharacter(c: Char): Boolean =
        (c.isISOControl() && c != '\t') || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' || c in "\u200E\u200F\u061C"
}
