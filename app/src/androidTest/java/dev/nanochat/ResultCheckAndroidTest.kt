package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ResultCheckAndroidTest {
    @Test fun verifierInitializesOnAndroidAndUsesPolishBoundaries() = runBlocking {
        assertFalse("Healthy verifier should not hold small talk", ResultCheck.shouldReview("Jak się masz?"))
        assertTrue(ResultCheck.shouldReview("Porównaj źródła i SPRAWDŹ budżet."))
        assertFalse(portableWordRegex("""\bwyślij\b""").containsMatchIn("wyślijż"))
        assertTrue(portableWordRegex("""\bwyślij\b""").containsMatchIn("„WYŚLIJ”"))
        val corrected = ResultCheck.review("Zwróć wyłącznie poprawny JSON", "Nie jest JSON.", emptyList()) { _, _, _ ->
            """{"odpowiedź":"źródło","godzina":null}"""
        }
        assertTrue(corrected.corrected)
        assertFalse(corrected.unresolved)
        val unbacked = ResultCheck.review("Zapisz PDF", "Zapisałam plik nie-ma.pdf.", emptyList()) { _, _, _ -> "KEEP" }
        assertTrue(unbacked.unresolved)
        assertFalse(unbacked.text.startsWith("Zapisałam"))
    }

    @Test fun voiceAndWorkflowUseSamePortableMatching() {
        val notes = listOf(VoiceNotePart(0, "SPRAWDŹ papier. Nie trzeba dzwonić."))
        assertEquals(listOf("SPRAWDŹ papier."), ProVoiceNotes.actions(notes).map { it.text })
        val input = "Zrób listę\nZróbże listę"
        assertEquals("Zrób listę", WorkflowText.filter(input, WorkflowFilter.TASKS))
    }
}
