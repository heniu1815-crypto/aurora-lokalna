package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ScanPdfAndroidTest {
    @Test fun originalOrderPrecedesSearchablePolishAppendix() {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("aurora-scan-test-", ".pdf", context.cacheDir)
        try {
            val pdf = PdfDocument()
            try {
                for ((i, color) in listOf(Color.RED, Color.BLUE).withIndex()) {
                    val bitmap = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(color)
                        ScanPdf.appendImage(pdf, bitmap, i + 1)
                    } finally { bitmap.recycle() }
                }
                ScanPdf.appendSearchableText(pdf, 2, listOf(ScanOcrResult("Zażółć gęślą jaźń"), ScanOcrResult("Łódź 123"))) {}
                file.outputStream().use { pdf.writeTo(it) }
            } finally { pdf.close() }
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                assertEquals(4, renderer.pageCount)
                for ((i, expected) in listOf(Color.RED, Color.BLUE).withIndex()) renderer.openPage(i).use { page ->
                    val rendered = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
                    try {
                        page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val actual = rendered.getPixel(60, 80)
                        assertEquals(Color.red(expected).toFloat(), Color.red(actual).toFloat(), 3f)
                        assertEquals(Color.blue(expected).toFloat(), Color.blue(actual).toFloat(), 3f)
                    } finally { rendered.recycle() }
                }
                renderer.openPage(2).use { page -> assertTrue(page.textContents.joinToString(" ") { it.text }.contains("Zażółć gęślą jaźń")) }
                renderer.openPage(3).use { page -> assertTrue(page.textContents.joinToString(" ") { it.text }.contains("Łódź 123")) }
            }
        } finally { file.delete() }
    }
}
