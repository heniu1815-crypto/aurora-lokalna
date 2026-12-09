package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MissionSourceReaderDeviceTest {
    @Test fun physicalLinesAndPolishArePreservedCsvRetainsItsTwoReferences() = project { root ->
        File(root, "Źródło.TXT").writeText("\uFEFFCena: 2 899,00 zł\r\n\r\nTermin: środa\r\n")
        val source = MissionSourceReader.read(root, "Źródło.TXT")
        assertEquals(listOf("wiersz 1", "wiersz 3"), source.excerpts.map { it.location })
        assertEquals(listOf("Cena: 2 899,00 zł", "Termin: środa"), source.excerpts.map { it.text })
        assertTrue(source.gaps.isEmpty())

        File(root, "oferta.csv").writeText("\r\nCena;Termin;Opis\r\n\"2 899,00 zł\";środa;\"Mebel; dąb\"\r\n")
        val csv = MissionSourceReader.read(root, "oferta.csv")
        assertEquals(listOf("Cena: 2 899,00 zł", "Termin: środa", "Opis: Mebel; dąb"), csv.excerpts.map { it.text })
        assertTrue(csv.excerpts.all { it.location == "wiersze 2 i 3" })
        assertTrue(csv.gaps.isEmpty())
    }

    @Test fun invalidUtf8UnsafeLinkOversizeAndTruncatedFieldsDoNotBecomeEvidence() = project { root ->
        File(root, "bad.txt").writeBytes(byteArrayOf(0xc3.toByte(), 0x28))
        val bad = MissionSourceReader.read(root, "bad.txt")
        assertTrue(bad.excerpts.isEmpty())
        assertTrue(bad.gaps.any { "UTF-8" in it })

        File(root, "private.txt").writeText("Cena: 100 zł")
        Files.createSymbolicLink(File(root, "offered.txt").toPath(), File(root, "private.txt").toPath())
        val symlink = MissionSourceReader.read(root, "offered.txt")
        assertTrue(symlink.excerpts.isEmpty())
        assertFalse(symlink.gaps.isEmpty())

        File(root, "oversize.txt").writeBytes(ByteArray(128 * 1024 + 1) { 0x61 })
        val large = MissionSourceReader.read(root, "oversize.txt")
        assertTrue(large.excerpts.isEmpty())
        assertTrue(large.gaps.any { "128 KiB" in it })

        File(root, "long.txt").writeText("Cena: " + "9".repeat(900) + "\nTermin: jutro")
        val clipped = MissionSourceReader.read(root, "long.txt")
        assertEquals(listOf("Termin: jutro"), clipped.excerpts.map { it.text })
        assertTrue(clipped.gaps.any { "wiersz 1" in it })
    }

    @Test fun pdfTextPageAndBlankPageDoNotShareConfidence() = project { root ->
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val file = File(root, "tekst-i-skan.pdf")
        val pdf = PdfDocument()
        try {
            val paint = Paint().apply { color = Color.BLACK; textSize = 22f }
            val text = pdf.startPage(PdfDocument.PageInfo.Builder(300, 240, 1).create())
            text.canvas.drawText("Cena: 2899 PLN", 30f, 60f, paint)
            pdf.finishPage(text)
            val noText = pdf.startPage(PdfDocument.PageInfo.Builder(300, 240, 2).create())
            noText.canvas.drawRect(20f, 20f, 250f, 120f, paint)
            pdf.finishPage(noText)
            val mixed = pdf.startPage(PdfDocument.PageInfo.Builder(300, 240, 3).create())
            mixed.canvas.drawText("Termin: jutro", 30f, 60f, paint)
            val scan = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            scan.eraseColor(Color.BLUE)
            try {
                mixed.canvas.drawBitmap(scan, 30f, 80f, paint)
                pdf.finishPage(mixed)
                file.outputStream().use(pdf::writeTo)
            } finally { scan.recycle() }
        } finally { pdf.close() }
        val result = MissionSourceReader.read(root, file.name)
        assertTrue(result.excerpts.any { it.location == "strona 1" && "2899" in it.text })
        assertFalse(result.excerpts.any { it.location == "strona 2" })
        assertTrue(result.gaps.any { "strona 2" in it && "OCR" in it })
        assertTrue(result.excerpts.any { it.location == "strona 3" && "jutro" in it.text })
        // An untagged raster may not be returned by every Android PDF module.
        assertFalse(result.gaps.any { "Brak dostępnej warstwy" in it && "strona 3" in it })
    }

    @Test fun pdfOnOlderAndroidReportsPreciselyWhatIsNotSupported() = project { root ->
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM)
        File(root, "starszy.pdf").writeText("%PDF-1.4")
        val result = MissionSourceReader.read(root, "starszy.pdf")
        assertTrue(result.excerpts.isEmpty())
        assertTrue(result.gaps.any { "Androida 15" in it })
    }

    private fun project(test: (File) -> Unit) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir, "test-offer-reader-" + UUID.randomUUID())
        check(root.mkdir())
        try { test(root) } finally { root.deleteRecursively() }
    }
}
