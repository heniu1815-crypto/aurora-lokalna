package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** PdfDocument needs Android's native implementation, which Robolectric does not provide. */
@RunWith(AndroidJUnit4::class)
class DocumentTest {
    @Test fun exactTextAndFormattedReportsRenderDifferentlyOnAndroid() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "quality-pdf-" + System.nanoTime())
        try {
            val workspace = Workspace(root)
            val sample = "# Łódź – raport\n\n## Wyniki\n- 12 sztuk"
            workspace.render("exact.pdf", ExportFormat.PDF, sample, literalPdf = true)
            workspace.render("report.pdf", ExportFormat.PDF, sample)
            fun page(name: String): Bitmap {
                val bitmap = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                PdfRenderer(ParcelFileDescriptor.open(workspace.file(name), ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                    assertEquals(1, renderer.pageCount)
                    renderer.openPage(0).use { it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                }
                return bitmap
            }
            val exact = page("exact.pdf")
            val report = page("report.pdf")
            try {
                assertFalse(exact.sameAs(report))
                val ink = Color.rgb(22, 43, 74)
                fun hasHeadingInk(b: Bitmap) = (48 until 500).any { x -> (48 until 160).any { y -> b.getPixel(x, y) == ink } }
                assertTrue("Report has a visibly styled heading", hasHeadingInk(report))
                assertFalse("Literal text must not be interpreted as a heading", hasHeadingInk(exact))
            } finally { exact.recycle(); report.recycle() }
        } finally { root.deleteRecursively() }
    }

    @Test fun agentCreatesReadableMultipagePdf() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "document-test-${System.nanoTime()}")
        try {
            val workspace = Workspace(root)
            workspace.write("report.md", "# Report\n" + (1..150).joinToString("\n") { "Line $it: a useful assistant document." })
            workspace.execute(org.json.JSONObject("""{"name":"create_pdf","source":"report.md","path":"report.pdf"}"""))
            val file = workspace.file("report.pdf")
            assertTrue(file.length() > 100)
            val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
            try {
                assertTrue(renderer.pageCount >= 3)
                val bitmap = android.graphics.Bitmap.createBitmap(595, 842, android.graphics.Bitmap.Config.ARGB_8888)
                renderer.openPage(0).use { it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                assertTrue((0 until 595 step 5).any { x -> (0 until 842 step 5).any { y -> bitmap.getPixel(x, y) == android.graphics.Color.BLACK } })
                bitmap.recycle()
            } finally { renderer.close() }
        } finally { root.deleteRecursively() }
    }
}
