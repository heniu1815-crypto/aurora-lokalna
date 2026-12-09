package dev.nanochat

import org.junit.Test
import org.junit.Assert.*

class ImageProjectTest {
    @Test fun roundTripRetainsOriginAndRedoBranch() {
        val first = ImageEdit(captions = listOf(ImageCaption("Zażółć gęślą jaźń\nJACU", font = CaptionFont.MONO)))
        val second = first.copy(format = ImageFormat.YOUTUBE, turns = 1, mirror = true, panY = .7f,
            captions = first.captions + ImageCaption("Edytuj mnie", color = CaptionColor.YELLOW))
        val current = ImageProject.start("źródło.png").edit(first).edit(second).undo()
        val loaded = ImageProjectJson.decode(ImageProjectJson.encode(current))
        assertEquals(current, loaded)
        assertEquals(first, loaded.spec)
        assertEquals(second, loaded.redo().spec)
        assertEquals(ImageEdit(), loaded.undo().spec)
    }

    @Test fun newEditTruncatesRedoAndHistoryIsBounded() {
        var current = ImageProject.start("local.png")
        repeat(40) { current = current.edit(current.spec.copy(turns = it % 4)) }
        assertEquals(24, current.history.size)
        assertFalse(current.undo().edit(current.spec.copy(mirror = true)).canRedo)
    }

    @Test fun exportsHaveExactDimensionsAndLeaveNoUncoveredEdges() {
        val wanted = mapOf(ImageFormat.YOUTUBE to (1280 to 720), ImageFormat.SQUARE to (1080 to 1080), ImageFormat.VERTICAL to (1080 to 1920))
        for (format in wanted.keys) for (turn in 0..3) for (pan in listOf(0f, .5f, 1f)) {
            val result = ImageGeometry.calculate(380, 420, ImageEdit(turns = turn, format = format, panX = pan, panY = pan))
            assertEquals(wanted[format], result.width to result.height)
            val extentX = result.scale * (if (turn % 2 == 0) 380 else 420) * .5f
            val extentY = result.scale * (if (turn % 2 == 0) 420 else 380) * .5f
            assertTrue(result.translateX - extentX <= .001f)
            assertTrue(result.translateY - extentY <= .001f)
            assertTrue(result.translateX + extentX + .001f >= result.width)
            assertTrue(result.translateY + extentY + .001f >= result.height)
        }
    }

    @Test fun chatMovesOnlySelectedLayerAndCanUndo() {
        val base = ImageEdit(captions = listOf(ImageCaption("Wielki tytuł"), ImageCaption("Podpis")), saturation = 1.4f, format = ImageFormat.VERTICAL)
        val current = ImageProject.start("source.png").edit(base)
        val moved = checkNotNull(CaptionProjectCommand.parse("Przesuń tytuł nr 1 wyżej i zmniejsz go, resztę zostaw.")).applyTo(current)
        assertEquals(.74f, moved.spec.captions[0].y, .0001f)
        assertEquals(.072f, moved.spec.captions[0].size, .0001f)
        assertEquals(base.captions[0].text, moved.spec.captions[0].text)
        assertEquals(base.captions[1], moved.spec.captions[1])
        assertEquals(base.copy(captions = moved.spec.captions), moved.spec)
        assertEquals(current.spec, checkNotNull(CaptionProjectCommand.parse("Cofnij ostatnią edycję obrazu")).applyTo(moved).spec)
        assertNull(CaptionProjectCommand.parse("Jak przesunąć napis w Photoshopie?"))
        assertEquals(moved.spec.copy(format = ImageFormat.YOUTUBE),
            checkNotNull(CaptionProjectCommand.parse("Ustaw format obrazu na YouTube 16:9")).applyTo(moved).spec)
    }
}
