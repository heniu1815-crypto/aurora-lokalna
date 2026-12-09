package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProDocumentsDeviceTest {
    @Test fun bundledPolishOcrReadsImageOnlyPdfAndKeepsRealPageNumber() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = ProjectStore(context.filesDir).workspace(ProjectStore.DEFAULT)
        val file = workspace.file("test-ocr-${System.nanoTime()}.pdf")
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 55f; color = Color.BLACK; typeface = Typeface.DEFAULT }
        val bitmap = Bitmap.createBitmap(950, 330, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply { drawColor(Color.WHITE); drawText("Zażółć gęślą jaźń", 55f, 130f, paint); drawText("Łódź 2026", 55f, 230f, paint) }
            val pdf = PdfDocument()
            try {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(950, 330, 1).create())
                page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                pdf.finishPage(page)
                file.outputStream().use { pdf.writeTo(it) }
            } finally { pdf.close() }
            val result = ProDocuments(context).extract(Uri.fromFile(file))
            assertEquals(1, result.pages.single().number)
            assertTrue(result.pages.single().words.isNotEmpty())
            assertTrue(ProDocumentAlgorithms.fold(result.plainText()).contains("2026"))
            assertTrue(ProDocumentAlgorithms.fold(result.plainText()).contains("lodz"))
        } finally { bitmap.recycle(); file.delete() }
    }

    @Test fun docxAndTextBatchExportSourcesAndDiff() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = ProjectStore(context.filesDir).workspace(ProjectStore.DEFAULT)
        val first = workspace.file("test-porownanie-${System.nanoTime()}.docx")
        val next = workspace.file("test-porownanie-${System.nanoTime()}.txt")
        try {
            workspace.render(first.name, ExportFormat.DOCX, "Rok 2026\nWartość: zł 40")
            workspace.write(next.name, "Rok 2026\nWartość: zł 60")
            val service = ProDocuments(context)
            val a = Uri.fromFile(first)
            val b = Uri.fromFile(next)
            val comparison = service.compare(a, b)
            assertTrue(comparison.contains("− A:2  Wartość: zł 40"))
            assertTrue(comparison.contains("+ B:2  Wartość: zł 60"))
            val batch = service.batch(listOf(a, b))
            assertTrue(batch.contains("${first.name}, wiersz 2"))
            assertTrue(batch.contains("${next.name}, wiersz 2"))
        } finally { first.delete(); next.delete() }
    }
}
