package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ProModeTest {
    @Test fun polishDecimalAndTime() {
        assertEquals("36", ProNativeRoute.answer("Oblicz 7,2 × 5"))
        assertEquals("873 min = 14 godz. 33 min.", ProNativeRoute.answer("873 min na godziny"))
    }

    @Test fun limitsAndDivision() {
        assertEquals("0,5", ProNativeRoute.answer("ile to 1 / 2?"))
        assertTrue(ProNativeRoute.answer("oblicz 1 / 3")!!.startsWith("≈ "))
        assertEquals("Nie można dzielić przez zero.", ProNativeRoute.answer("policz 1 / 0"))
        assertNull(ProNativeRoute.answer("policz 3 + 5 * 2"))
        assertNull(ProNativeRoute.answer("porównaj 3 + 5 z 9"))
    }
}
