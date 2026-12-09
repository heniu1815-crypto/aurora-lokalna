package dev.nanochat

import org.junit.Test
import org.junit.Assert.*

class ScanDraftTest {
    @Test fun savesOnlySafePageIdAndSettings() {
        val page = ScanPage("a".repeat(32), 3, ScanFinish.DOCUMENT)
        assertEquals(page, ScanPage.parse(page.serialize()))
        assertNull(ScanPage.parse("../../file:0:ORIGINAL"))
        assertNull(ScanPage.parse("${page.id}:4:ORIGINAL"))
        assertNull(ScanPage.parse("${page.id}:0:INJECT"))
    }

    @Test fun keepsPageIdentityAndEditsWhenReordered() {
        val left = ScanPage("a".repeat(32), 1)
        val middle = ScanPage("b".repeat(32), finish = ScanFinish.GRAY)
        val right = ScanPage("c".repeat(32), 3, ScanFinish.DOCUMENT)
        val original = listOf(left, middle, right)
        assertEquals(listOf(middle, left, right), original.moveScanPage(1, -1))
        assertEquals(listOf(left, right, middle), original.moveScanPage(1, 1))
        assertEquals(original, original.moveScanPage(0, -1))
        assertEquals(original, original.moveScanPage(2, 1))
    }

    @Test fun fitsPhotoWithoutCroppingOrDistortion() {
        val box = fitScanPage(1200, 900, 842, 595)
        assertEquals(842f / 2f, (box.left + box.right) / 2, .0001f)
        assertEquals(595f / 2f, (box.top + box.bottom) / 2, .0001f)
        assertEquals(4f / 3f, (box.right - box.left) / (box.bottom - box.top), .0001f)
        assertTrue(box.left >= 14f && box.right <= 828f && box.top >= 14f && box.bottom <= 581f)
    }

    @Test fun polishTextRemainsSearchableAndMultiline() {
        assertEquals("Zażółć gęślą jaźń\n\nŁódź 123", normalizedScanText(" Zażółć\t gęślą jaźń\r\n\nŁódź\u0000 123\t "))
    }
}
