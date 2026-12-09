package dev.nanochat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.UUID

/** Uses the composer's exact command parser and the real offline mission/tool/checkpoint pipeline. */
@RunWith(AndroidJUnit4::class)
class OfferMissionDeviceTest {
    @Test fun txtAndCsvProduceCheckedReportAndPdfWithoutModel() = runBlocking {
        withHarness {
            workspace.write("oferta Łódź.txt", "Cena brutto: 1 270,40 PLN\nDostawa: 5 dni\n")
            workspace.write("oferta B.csv", "pole;wartość\r\nCena brutto;1275,90 PLN\r\nDostawa;2 dni\r\n")
            val mission = begin("Porównaj oferty: oferta Łódź.txt; oferta B.csv i zapisz PDF")
            assertEquals(MissionStop.FINISHED, run(mission))
            assertEquals(List(3) { MissionStatus.DONE }, saved().steps.map { it.status })
            val report = report()
            assertTrue(report.contains("oferta Łódź.txt"))
            assertTrue(report.contains("oferta B.csv"))
            assertTrue(report.contains("[1, wiersz 1] Cena brutto: 1 270,40 PLN"))
            assertTrue(report.contains("[2, wiersz 2] Cena brutto: 1275,90 PLN"))
            assertTrue(report.contains("[2, wiersz 3] Dostawa: 2 dni"))
            assertTrue(report.contains("Najniższa porównywalna cena z oznaczonych pól: [1] · 1270,4 PLN brutto"))
            assertNull(saved().steps[0].file)
            assertNotNull(saved().steps[0].contentSha256)
            assertEquals(1, workspace.list().count { it.name.endsWith(".pdf") })
            PdfRenderer(ParcelFileDescriptor.open(exported(), ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                assertTrue(renderer.pageCount > 0)
                if (Build.VERSION.SDK_INT >= 35) assertEquals(compact(report), compact(readPdf(renderer)))
            }
        }
    }

    @Test fun resumeUsesFrozenInputAndRecoversAlreadyPublishedPdfExactlyOnce() = runBlocking {
        withHarness {
            workspace.write("a.txt", "Cena brutto: 125 PLN")
            workspace.write("b.txt", "Cena brutto: 135 PLN")
            val mission = begin("Porównaj oferty: a.txt; b.txt")
            assertEquals(MissionStop.SINGLE, run(mission, single = true))
            val scanned = saved()
            assertEquals(1, scanned.next)
            assertEquals(MissionStatus.DONE, scanned.steps[0].status)
            workspace.write("b.txt", "Cena brutto: 235 PLN", overwrite = true)
            assertTrue(workspace.file("a.txt").delete())
            assertEquals(MissionStop.SINGLE, run(scanned, single = true))
            val beforeExport = saved()
            assertEquals(2, beforeExport.next)
            assertEquals(scanned.steps[0].contentSha256, beforeExport.steps[0].contentSha256)
            assertTrue(report().contains("125 PLN"))
            assertTrue(report().contains("135 PLN"))
            assertFalse(report().contains("235 PLN"))

            lateinit var published: MissionObservation
            try {
                run(beforeExport, afterTool = { i, result ->
                    assertEquals(2, i)
                    published = result
                    // Interruption after journal publication, before persisting the step result.
                    throw CancellationException("Simulated interruption after publication")
                })
                fail("Expected interruption after journal publication")
            } catch (_: CancellationException) {
                val interrupted = saved()
                assertEquals(2, interrupted.next)
                assertEquals(MissionStatus.WAIT, interrupted.steps[2].status)
                assertEquals(beforeExport.steps.take(2), interrupted.steps.take(2))
                val publishedFile = workspace.file(checkNotNull(published.file))
                val hash = sha256(publishedFile)
                assertEquals(MissionStop.FINISHED, run(interrupted))
                assertEquals(publishedFile, exported())
                assertEquals(hash, sha256(exported()))
                assertTrue(saved().steps[2].result.contains("Odzyskano"))
                assertEquals(1, workspace.list().count { it.name.endsWith(".pdf") })
            }
        }
    }

    @Test fun missingSourceIsPartialAndDoesNotInventComparablePrice() = runBlocking {
        withHarness {
            workspace.write("a.txt", "Cena brutto: 890 PLN")
            val mission = begin("Porównaj oferty: a.txt; niedostępna.txt")
            assertEquals(MissionStop.FINISHED, run(mission))
            assertEquals(List(3) { MissionStatus.PARTIAL_DONE }, saved().steps.map { it.status })
            val report = report()
            assertTrue(report.contains("niedostępna.txt"))
            assertTrue(report.contains("ograniczenia"))
            assertTrue(report.contains("890 PLN"))
            assertTrue(report.contains("Nie wskazano najniższej ceny"))
            assertFalse(report.contains("Najniższa porównywalna cena"))
            assertTrue(exported().isFile)
        }
    }

    @Test fun changedReportBlocksPdfPublication() = runBlocking {
        withHarness {
            workspace.write("a.txt", "Cena brutto: 125 PLN")
            workspace.write("b.txt", "Cena brutto: 135 PLN")
            val mission = begin("Porównaj oferty: a.txt; b.txt")
            assertEquals(MissionStop.SINGLE, run(mission, single = true))
            assertEquals(MissionStop.SINGLE, run(saved(), single = true))
            val beforeExport = saved()
            val name = checkNotNull(beforeExport.steps[1].file)
            workspace.write(name, "podmieniony raport: cena brutto 1 PLN", overwrite = true)
            assertEquals(MissionStop.ERROR, run(beforeExport))
            assertEquals(MissionStatus.BLOCKED, saved().steps[2].status)
            assertTrue(saved().steps[2].detail.isNotBlank())
            assertEquals(0, workspace.list().count { it.name.endsWith(".pdf") })
            assertEquals("podmieniony raport: cena brutto 1 PLN", workspace.read(name))
        }
    }

    @Test fun searchablePdfWithScannedMiddlePageKeepsPhysicalPageReference() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        withHarness {
            val sourcePdf = workspace.file("oferta źródłowa.pdf")
            val scan = Bitmap.createBitmap(360, 80, Bitmap.Config.ARGB_8888)
            try {
                PdfDocument().useDocument { doc ->
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f; color = Color.BLACK }
                    scan.eraseColor(Color.WHITE)
                    android.graphics.Canvas(scan).drawText("Cena brutto: 777 PLN", 10f, 35f, paint)
                    fun page(n: Int, text: String?) {
                        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, n).create())
                        if (text == null) page.canvas.drawBitmap(scan, 40f, 60f, null)
                        else page.canvas.drawText(text, 40f, 60f, paint)
                        doc.finishPage(page)
                    }
                    page(1, "Cena brutto: 790 PLN")
                    page(2, null)
                    page(3, "Dostawa: 4 dni do Łodzi")
                    sourcePdf.outputStream().use { doc.writeTo(it) }
                }
            } finally { scan.recycle() }
            workspace.write("druga.txt", "Cena brutto: 800 PLN\nDostawa: 5 dni do Łodzi")
            val mission = begin("Porównaj oferty: oferta źródłowa.pdf; druga.txt")
            assertEquals(MissionStop.FINISHED, run(mission))
            assertEquals(List(3) { MissionStatus.PARTIAL_DONE }, saved().steps.map { it.status })
            val report = report()
            assertTrue(report, report.contains("[1, strona 1] Cena brutto: 790 PLN"))
            assertTrue(report, report.contains("[1, strona 3] Dostawa: 4 dni do Łodzi"))
            assertTrue(report, report.contains("strona 2") && report.contains("OCR"))
            assertFalse(report, report.contains("777 PLN"))
        }
    }

    @Test fun multipagePolishPdfPreservesAllReportText() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        withHarness {
            val polish = "Zażółć gęślą jaźń. Żółć, Śląsk, Łódź i źródłowe warunki."
            val names = (1..5).map { "oferta-$it.txt" }
            names.forEachIndexed { i, name ->
                workspace.write(name, buildString {
                    appendLine("Cena brutto: ${800+i} PLN")
                    listOf("Dostawa", "Gwarancja", "Płatność", "Ważność").forEach { label ->
                        appendLine("$label: ${i+1}. ${polish.repeat(4)}")
                    }
                })
            }
            val mission = begin("Porównaj oferty: " + names.joinToString("; "))
            assertEquals(MissionStop.FINISHED, run(mission))
            val expected = report()
            PdfRenderer(ParcelFileDescriptor.open(exported(), ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                assertTrue("Fixture must span multiple pages; got ${renderer.pageCount}", renderer.pageCount >= 2)
                assertEquals(compact(expected), compact(readPdf(renderer)))
            }
        }
    }

    private suspend fun withHarness(body: suspend Harness.() -> Unit) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir, "test-offer-mission-" + UUID.randomUUID())
        try { Harness(ctx, root).body() } finally { root.deleteRecursively() }
    }

    private class Harness(private val ctx: Context, private val root: File) {
        val workspace = Workspace(File(root, "workspace"))
        private val session = UUID.randomUUID().toString()

        fun begin(text: String): Mission = checkNotNull(OfferMission.command(text)).also { MissionStore(root).put(session, it) }
        fun saved(): Mission = checkNotNull(MissionStore(root).get(session))
        fun report(): String = workspace.read(checkNotNull(saved().steps[1].file))
        fun exported(): File = workspace.file(checkNotNull(saved().steps[2].file))

        suspend fun run(
            start: Mission, single: Boolean = false,
            afterTool: (Int, MissionObservation) -> Unit = { _, _ -> },
        ): MissionStop {
            val tools = MissionTools(ctx, workspace)
            return MissionLoop.run(start, single, null, { MissionStore(root).put(session, it) }) { mission, index ->
                assertFalse("Offline pilot must not use a network step", mission.steps[index].action.network)
                tools.local(mission, index) { _, _, _ -> fail("Offline pilot must not call the model"); error("model called") }
                    .also { afterTool(index, it) }
            }
        }
    }

    @android.annotation.TargetApi(35)
    private fun readPdf(renderer: PdfRenderer): String = buildString {
        repeat(renderer.pageCount) { index ->
            renderer.openPage(index).use { page -> page.textContents.forEach { append(it.text) } }
        }
    }

    private fun compact(text: CharSequence): String = Normalizer.normalize(text, Normalizer.Form.NFC)
        .filterNot { it.isWhitespace() || it == '\u00a0' || it == '\u202f' }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private fun PdfDocument.useDocument(block: (PdfDocument) -> Unit) {
        try { block(this) } finally { close() }
    }
}
