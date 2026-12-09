package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ResultCheckTest {
    @Test fun catchWrongArithmeticAndRecheckRepair() = runBlocking {
        val fixed = ResultCheck.review("Oblicz koszt", "179 + 89 + 119 + 9 + 19 = 317", emptyList()) { _, input, _ ->
            assertTrue(input.contains("415"))
            "179 + 89 + 119 + 9 + 19 = 415"
        }
        assertTrue(fixed.corrected)
        assertFalse(fixed.unresolved)
        assertTrue(fixed.text.endsWith("415"))
    }

    @Test fun noFalseCompletionWhenReviewerRepeatsIt() = runBlocking {
        val checked = ResultCheck.review("Wyślij mail", "Wysłałam mail.", emptyList()) { _, _, _ -> "Wysłałam mail." }
        assertTrue(checked.unresolved)
        assertFalse(checked.text.startsWith("Wysłałam"))
    }

    @Test fun matchingReceiptIsRequiredForNamedFile() = runBlocking {
        val proof = listOf(ResultCheck.Proof(ResultCheck.Operation.FILE, "ok.pdf"))
        val actual = ResultCheck.review("Zapisz PDF", "Zapisałam plik ok.pdf.", proof) { _, _, _ -> "KEEP" }
        val invented = ResultCheck.review("Zapisz PDF", "Zapisałam plik inny.pdf.", proof) { _, _, _ -> "KEEP" }
        assertFalse(actual.unresolved)
        assertTrue(invented.unresolved)
    }

    @Test fun createdCsvClaimWithoutReceiptIsRejected() = runBlocking {
        val claim = "Stworzyłam pusty plik CSV z nagłówkami: ID, Miasto, Kwota."
        val checked = ResultCheck.review("Utwórz pusty plik CSV", claim, emptyList()) { _, _, _ -> claim }
        assertTrue(checked.unresolved)
        assertFalse(checked.text.startsWith("Stworzyłam"))
    }

    @Test fun appPreviewClaimRequiresReceiptEvenWhenModelInsists() = runBlocking {
        val claim = "Oto podgląd licznika w aplikacji."
        val checked = ResultCheck.review("Utwórz artefakt HTML", claim, emptyList()) { _, _, _ -> claim }
        assertTrue(checked.unresolved)
        assertFalse(checked.text.startsWith("Oto podgląd"))
        val textOnly = ResultCheck.review("Streść tekst", "Oto podgląd podsumowania:", emptyList(), allowSemantic = false) { _, _, _ -> null }
        assertFalse(textOnly.unresolved)
    }

    @Test fun repairHasNoAuthorityToCallToolsAndChecksFormatAgain() = runBlocking {
        val bad = ResultCheck.review("Ułóż dokładnie 2 punkty", "- A", emptyList()) { _, _, _ ->
            "<tool>{}</tool>\n- A\n- B"
        }
        val good = ResultCheck.review("Ułóż dokładnie 2 punkty", "- A", emptyList()) { _, _, _ -> "- A\n- B" }
        assertTrue(bad.unresolved)
        assertFalse(bad.text.contains("<tool>"))
        assertTrue(good.corrected)
        val json = ResultCheck.review("Zwróć tylko JSON", "To nie jest JSON", emptyList()) { _, _, _ -> """{"ok":true}""" }
        assertTrue(json.corrected)
    }

    @Test fun smallTalkStaysStreamingAndDraftCanQuoteAnAction() = runBlocking {
        assertFalse(ResultCheck.shouldReview("Jak się masz?"))
        assertTrue(ResultCheck.shouldReview("Porównaj te warianty i sprawdź budżet"))
        val quote = ResultCheck.review("Napisz scenariusz", "Wysłałam list. Wreszcie.", emptyList()) { _, _, _ ->
            error("Prosty tekst nie wymaga dodatkowego przebiegu")
        }
        assertFalse(quote.unresolved)
        assertEquals("Wysłałam list. Wreszcie.", quote.text)
    }

    @Test fun unknownSecondPassDoesNotPassKnownBadArithmetic() = runBlocking {
        val checked = ResultCheck.review("Oblicz", "Wynik: 5 + 6 = 19.", emptyList()) { _, _, _ -> null }
        assertTrue(checked.unresolved)
        assertTrue(checked.text.contains("5 + 6 = 11"))
        assertFalse(checked.text.contains("= 19"))
    }

    @Test fun bulletedArithmeticIsNotTreatedAsANegativeNumber() = runBlocking {
        val verified = ResultCheck.review("Wypisz wyniki", "- 5 + 6 = 11", emptyList()) { _, _, _ ->
            error("Correct elementary equation must not trigger repair")
        }
        assertFalse(verified.unresolved)
    }

    @Test fun largeDraftIsNeverReplacedUsingATruncatedExcerpt() = runBlocking {
        var reviewed = false
        val draft = "Treść dokumentu. ".repeat(600)
        val result = ResultCheck.review("Przeanalizuj dokument", draft, emptyList()) { _, _, _ ->
            reviewed = true
            "Skrócony tekst"
        }
        assertFalse(reviewed)
        assertEquals(draft, result.text)
    }
}
