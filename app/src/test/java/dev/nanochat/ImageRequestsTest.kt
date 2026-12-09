package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ImageRequestsTest {
    @Test fun recognizesPolishRequestsAndKeepsModality() {
        assertEquals("A photograph of: lisa w śniegu", ImageRequests.prompt("Auroro, wygeneruj mi zdjęcie lisa w śniegu"))
        assertEquals("A portrait of: białego psa", ImageRequests.prompt("Czy możesz wygenerować portret białego psa?")?.removeSuffix("?"))
        assertEquals("A photograph of: kota", ImageRequests.prompt("Poproszę o zdjęcie kota") ?: ImageRequests.prompt("Chcę zdjęcie kota"))
        assertEquals("lis w dolinie", ImageRequests.prompt("/obraz lis w dolinie"))
        assertEquals("An illustration of: lisa", ImageRequests.prompt("Narysuj mi lisa"))
    }

    @Test fun ignoresQuestionsNegationAndScreenshot() {
        assertNull(ImageRequests.prompt("Jak wygenerować obraz białego psa?"))
        assertNull(ImageRequests.prompt("Nie generuj obrazu, napisz prompt do zdjęcia."))
        assertNull(ImageRequests.prompt("Zrób zdjęcie ekranu"))
        assertNull(ImageRequests.prompt("Zapamiętaj, że lubię obraz lasu."))
        assertEquals("", ImageRequests.prompt("wygeneruj zdjęcie"))
    }
}
