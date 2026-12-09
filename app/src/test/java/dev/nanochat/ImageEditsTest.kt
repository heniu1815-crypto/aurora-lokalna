package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ImageEditsTest {
    @Test fun exactPolishCaptionAndMultiline() {
        val known = "JACU MIKOŁAJKI\nŁódź • świąteczna vixa"
        assertEquals(known, CaptionRequest.parse("/napis " + known)?.text)
        val cap = checkNotNull(CaptionRequest.parse("Dodaj napis „" + known + "” na górze po prawej na żółto."))
        assertEquals(known, cap.text)
        assertEquals(.74f, cap.x, .0001f)
        assertEquals(.14f, cap.y, .0001f)
        assertEquals(CaptionColor.YELLOW, cap.color)
    }

    @Test fun refusesUnrelatedOrAmbiguousRequests() {
        assertNull(CaptionRequest.parse("Jak dodać napis?"))
        assertNull(CaptionRequest.parse("Nie dodawaj napisu!"))
        assertNull(CaptionRequest.parse("Wygeneruj logo z napisem „ABC”"))
        assertEquals("", CaptionRequest.parse("Dodaj napis bez cudzysłowu")?.text)
        assertEquals("ZÓŁĆ: 20%", CaptionRequest.parse("Nałóż na zdjęciu tekst «ZÓŁĆ: 20%» na dole.")?.text)
    }

    @Test fun normalizesTransformAndPreventsExcessiveLayers() {
        val spec = ImageEdit(turns = -1, zoom = 100f, brightness = -.9f,
            saturation = 3f, captions = List(7) { ImageCaption("A".repeat(280), x = -1f) }).valid()
        assertEquals(3, spec.turns)
        assertEquals(3f, spec.zoom, .001f)
        assertEquals(-.4f, spec.brightness, .001f)
        assertEquals(2f, spec.saturation, .001f)
        assertEquals(5, spec.captions.size)
        assertEquals(240, spec.captions.first().text.length)
        assertEquals(0f, spec.captions.first().x, .001f)
    }
}
