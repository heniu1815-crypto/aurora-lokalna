package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AtomicFile
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import kotlin.coroutines.resume

internal data class ScanOcrResult(val text: String, val note: String? = null)
internal data class ScanExport(val name: String, val recognised: Int, val partial: Int)
internal typealias ScanProgress = suspend (String, Int, Int) -> Unit

/**
 * Image pages stay in their exact order at the start; searchable Polish text is a visible appendix.
 * Do not give the impression that words in the photographs themselves are selectable.
 */
internal object ScanPdf {
    suspend fun export(
        workspace: Workspace,
        images: ScanImages,
        orderedPages: List<ScanPage>,
        withOcr: Boolean,
        progress: ScanProgress,
    ): ScanExport = withContext(Dispatchers.IO) {
        require(orderedPages.size in 1..ScanPage.MAX_PAGES)
        require(orderedPages.map { it.id }.distinct().size == orderedPages.size)
        val state = currentCoroutineContext()
        val name = "Aurora-skan-${scanId().take(12)}.pdf"
        val outputFile = workspace.file(name)
        check(!outputFile.exists()) { "Plik wyjściowy już istnieje." }
        val text = mutableListOf<ScanOcrResult>()
        val pdf = PdfDocument()
        try {
            val reader = if (withOcr) TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) else null
            try {
                for ((i, page) in orderedPages.withIndex()) {
                    state.ensureActive()
                    progress(if (withOcr) "Odczyt i zapis strony" else "Zapis strony", i + 1, orderedPages.size)
                    val bitmap = images.bitmap(page, 1800)
                    try {
                        if (reader != null) {
                            val result = recognise(reader, bitmap)
                            text.add(result)
                        }
                        appendImage(pdf, bitmap, i + 1)
                    } finally { bitmap.recycle() }
                }
            } finally { reader?.close() }
            if (withOcr) {
                progress("Tworzenie załącznika z tekstem", orderedPages.size, orderedPages.size)
                appendSearchableText(pdf, orderedPages.size, text) { state.ensureActive() }
            }
            progress("Zapis pliku PDF", orderedPages.size, orderedPages.size)
            state.ensureActive()
            val atomic = AtomicFile(outputFile)
            val out = atomic.startWrite()
            try {
                pdf.writeTo(object : OutputStream() {
                    var written = 0L
                    private fun checkSize(size: Int) {
                        state.ensureActive()
                        written += size
                        check(written <= 56L * 1024 * 1024) { "Gotowy PDF jest za duży. Podziel skan na dwa pliki." }
                    }
                    override fun write(b: Int) { checkSize(1); out.write(b) }
                    override fun write(b: ByteArray, off: Int, len: Int) { checkSize(len); out.write(b, off, len) }
                })
                state.ensureActive()
                atomic.finishWrite(out)
            } catch (e: Exception) {
                atomic.failWrite(out)
                throw e
            }
        } finally { pdf.close() }
        ScanExport(name, text.count { it.text.isNotBlank() }, text.count { it.note != null })
    }

    internal fun appendImage(pdf: PdfDocument, bitmap: Bitmap, number: Int) {
        val landscape = bitmap.width > bitmap.height
        val w = if (landscape) 842 else 595
        val h = if (landscape) 595 else 842
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, number).create())
        try {
            val b = fitScanPage(bitmap.width, bitmap.height, w, h)
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawBitmap(bitmap, null, RectF(b.left, b.top, b.right, b.bottom),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } finally { pdf.finishPage(page) }
    }

    internal fun appendSearchableText(pdf: PdfDocument, photoCount: Int, results: List<ScanOcrResult>, check: () -> Unit) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 19f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        var pageNumber = photoCount + 1
        val width = 595
        val height = 842
        val margin = 35
        val lineTop = 90f
        val lineEnd = height - 42f
        for ((index, result) in results.withIndex()) {
            check()
            val transcript = buildString {
                append(result.text.ifBlank { "[Nie znaleziono czytelnego tekstu.]" })
                result.note?.let { append("\n\n["); append(it); append(']') }
            }
            var offset = 0
            var continuation = false
            while (offset < transcript.length) {
                check()
                val remaining = transcript.substring(offset)
                val natural = StaticLayout.Builder.obtain(remaining, 0, remaining.length, paint, width - 2 * margin)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(true).build()
                val lines = (0 until natural.lineCount).takeWhile { natural.getLineBottom(it) <= lineEnd - lineTop }.size.coerceAtLeast(1)
                val count = natural.getLineEnd(lines - 1).coerceIn(1, remaining.length)
                val visible = StaticLayout.Builder.obtain(remaining, 0, count, paint, width - 2 * margin)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(true).build()
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber++).create())
                try {
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawText("Tekst OCR · strona skanu ${index + 1}/$photoCount", margin.toFloat(), 48f, title)
                    page.canvas.drawText(if (continuation) "Dalszy ciąg odczytu. Oryginał jest na stronie ${index + 1}."
                        else "Tekst rozpoznany automatycznie. Sprawdź z oryginałem.", margin.toFloat(), 69f, paint)
                    drawLayout(page.canvas, margin, lineTop, visible)
                } finally { pdf.finishPage(page) }
                offset += count
                continuation = true
            }
        }
    }

    private fun drawLayout(canvas: Canvas, margin: Int, y: Float, text: StaticLayout) {
        canvas.save()
        canvas.translate(margin.toFloat(), y)
        text.draw(canvas)
        canvas.restore()
    }

    private suspend fun recognise(reader: com.google.mlkit.vision.text.TextRecognizer, bitmap: Bitmap): ScanOcrResult {
        // ML Kit may still read its input if we time out or leave the scanner; a task owns its copy.
        val result = try {
            withTimeoutOrNull<ScanOcrResult>(35_000) {
                suspendCancellableCoroutine<ScanOcrResult> { continuation ->
                    val input = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    if (input == null) {
                        continuation.resume(ScanOcrResult("", "Brak pamięci do odczytu tej strony."))
                        return@suspendCancellableCoroutine
                    }
                    try {
                        reader.process(InputImage.fromBitmap(input, 0))
                            .addOnCompleteListener(java.util.concurrent.Executor { it.run() }) { result ->
                                val value = try {
                                    if (!result.isSuccessful) ScanOcrResult("", "Nie udało się rozpoznać tekstu tej strony.")
                                    else {
                                        val recognized = normalizedScanText(result.result.text)
                                        val cutoff = 7500
                                        if (recognized.length > cutoff) ScanOcrResult(
                                            recognized.take(cutoff).substringBeforeLast(' ', recognized.take(cutoff)),
                                            "Tekst przekroczył limit i został skrócony."
                                        ) else ScanOcrResult(recognized)
                                    }
                                } catch (_: Exception) { ScanOcrResult("", "Nie udało się odczytać wyniku OCR.") }
                                finally { input.recycle() }
                                if (continuation.isActive) continuation.resume(value)
                            }
                    } catch (_: Exception) {
                        input.recycle()
                        if (continuation.isActive) continuation.resume(ScanOcrResult("", "Nie udało się uruchomić OCR."))
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        return result ?: ScanOcrResult("", "Odczyt trwał za długo. Strona graficzna została zachowana.")
    }
}
