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

@RunWith(AndroidJUnit4::class)
class FormStudioPdfInstrumentedTest {
    @Test fun pdfOpensRendersAndContinuesAcrossPagesWithoutOverwrite() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val testDir = File(ctx.cacheDir, "form-smoke-${formId()}")
        val workspace = Workspace(File(testDir, "workspace"))
        try {
            val template = FormStudioLogic.builtIns()[1]
            val draft = FormDraft("draft", "Świąteczny protokół", template,
                mapOf("temat" to "Łódź i Wrocław", "tresc" to List(55) { "Żółć, łabędź, źródło, chmura. Wiersz ${it + 1}." }.joinToString("\n")), 0)
            val first = FormStudioExport.export(workspace, draft, ExportFormat.PDF)
            val second = FormStudioExport.export(workspace, draft, ExportFormat.PDF)
            assertNotEquals(first, second)
            val path = workspace.file(first)
            assertTrue(path.length() > 1000)
            PdfRenderer(ParcelFileDescriptor.open(path, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                assertTrue(renderer.pageCount >= 2)
                for (n in 0 until renderer.pageCount) {
                    renderer.openPage(n).use { page ->
                        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            assertTrue("No rendered ink on page ${n + 1}", (76..650 step 2).any { y ->
                                (48..548 step 2).any { x -> bitmap.getPixel(x, y) != Color.WHITE }
                            })
                        } finally { bitmap.recycle() }
                    }
                }
            }
        } finally { testDir.deleteRecursively() }
    }
}
