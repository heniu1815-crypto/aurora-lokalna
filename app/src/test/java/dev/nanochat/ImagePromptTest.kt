package dev.nanochat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ImagePromptTest {
    private fun answer(core: String, finish: String) = JSONObject().put("core", core).put("finish", finish).toString()

    @Test fun assemblesTheFaithfulCoreFirst() {
        val plan = ImagePrompt.parse("zdjęcie 2 lisów na śniegu, bez ludzi",
            answer("Photograph of two foxes in snow, unoccupied surroundings", "sharp focus on the foxes"))
        assertEquals("Photograph of two foxes in snow, unoccupied surroundings, sharp focus on the foxes", plan.fit { it.length / 2 })
    }

    @Test fun dropsOnlyFinishOverTokenBudget() {
        val plan = ImagePrompt.parse("zdjęcie kota", answer("Photo of a grey cat", "soft diffused light"))
        assertEquals("Photo of a grey cat", plan.fit { if (it.contains("light")) 76 else 74 })
        assertThrows(IllegalArgumentException::class.java) { plan.fit { 76 } }
    }

    @Test fun guardsNumericCountAndVerbatimLettering() {
        assertThrows(IllegalArgumentException::class.java) {
            ImagePrompt.parse("3 kubki", answer("Two mugs", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ImagePrompt.parse("kubek z napisem „LAS”", answer("A mug with the word FOREST", ""))
        }
        val plan = ImagePrompt.parse("grafika z napisem „ZIELONY LAS”",
            answer("Illustration featuring the exact lettering \"ZIELONY LAS\"", ""))
        assertTrue(plan.core.contains("ZIELONY LAS"))
    }

    @Test fun rejectsNonPromptAndDropsUnsupportedRefinement() {
        assertThrows(IllegalArgumentException::class.java) {
            ImagePrompt.parse("zdjęcie lisa", answer("Zdjęcie lisa na śniegu", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ImagePrompt.parse("zdjęcie lisa", "{ }")
        }
        val plan = ImagePrompt.parse("zdjęcie lisa", answer("Photograph of a fox in snow", "2 dogs in the distance"))
        assertEquals("", plan.finish)
    }

    @Test fun recognizesExactModeWithoutRewriting() {
        assertTrue(ImageRequests.isVerbatim("/obraz-en A fox in snow, side view."))
        assertEquals("A fox in snow, side view.", ImageRequests.prompt("/obraz-en A fox in snow, side view."))
        assertEquals("A fox in snow, side view.", ImagePrompt.verbatim("A fox in snow, side view.").fit { 9 })
        assertFalse(ImageRequests.isVerbatim("/obraz A fox"))
    }
}
