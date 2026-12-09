package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class RequiredDocumentContentTest {
    private val request = "Raport o szkoleniu. Podaj tylko te dane liczbowe: limit 480 zl, 12 osob, termin 18 stycznia. Nie wymyslaj danych. Ostatnie zdanie: Koniec raportu kontrolnego."

    @Test fun failedPixelCaseIsRejectedAsIncomplete() {
        val spec = RequiredDocumentContent.parse(request)
        assertTrue(spec.hasRequirements)
        val issues = spec.issues("# Plan\nTermin: 18 stycznia.\n# Kontrola\nAnaliza pozwoli rozpoznać obszary wymagające dalszej pracy")
        assertEquals(2, issues.size)
        assertTrue(issues.any { it.contains("2 z podanych") })
    }

    @Test fun allowsValidInflectionsAndEquivalentCurrencyNotation() {
        val content = "Limit wynosi 480 PLN dla 12 osób. Szkolenie odbędzie się 18 stycznia.\n\n**Koniec raportu kontrolnego.**"
        assertTrue(RequiredDocumentContent.parse(request).issues(content).isEmpty())
    }

    @Test fun noticesWrongUnitAndAClosingSentenceFollowedByUnwantedText() {
        val content = "Budżet 480 EUR dla 12 osób. Termin 18 stycznia.\nKoniec raportu kontrolnego. Miłego dnia!"
        assertEquals(2, RequiredDocumentContent.parse(request).issues(content).size)
    }

    @Test fun ignoresLengthDirectionsAndIncidentalNumbers() {
        assertFalse(RequiredDocumentContent.parse("Przygotuj 5 rozdziałów po 110 słów. Opisz lata 2000–2010.").hasRequirements)
    }

    @Test fun quoteDelimitersAndDecimalUnitsDoNotDropTheRequirements() {
        val checks = RequiredDocumentContent.parse("Dane liczbowe: 12,50 zł i 2 sztuki. Zakończ zdaniem: „Dziękuję za udział.”")
        assertTrue(checks.issues("12.5 PLN za 2 sztuki.\nDziękuję za udział.").isEmpty())
        assertEquals(2, checks.issues("12.5 PLN za 2 kg.\nTo nie dziękuję za udział.").size)
    }

    private val labeled = """Raport o szkoleniu.
Wymagane dane:
Zatwierdzony budżet: 480 zł
Szacowany koszt: 350 zł
Pojemność sali: 12 osób
Potwierdzona obecność: 8 osób

Ostatnie zdanie: Kosztorys wymaga akceptacji."""
    private val correct = """# Raport
Zatwierdzony budżet: 480 PLN
- Szacowany koszt: 350 zł
Pojemność sali: 12 osób
Potwierdzona obecność: 8 osób

Kosztorys wymaga akceptacji."""

    @Test fun labeledFactsAllowCorrectValuesButRejectSwappedPairsWithIdenticalNumbers() {
        val spec = RequiredDocumentContent.parse(labeled)
        assertTrue(spec.hasLabeledFacts)
        assertTrue(spec.issues(correct).isEmpty())
        val swapped = correct.replace("480 PLN", "350 PLN").replace("350 zł", "480 zł")
            .replace("12 osób", "8 osób").replace("8 osób\n\n", "12 osób\n\n")
        assertTrue(spec.issues(swapped).single().contains("4 z wymaganych"))
    }

    @Test fun labeledFactsRejectDuplicateContradictoryOrMultiValueRows() {
        val spec = RequiredDocumentContent.parse(labeled)
        assertTrue(spec.issues(correct.replace("480 PLN", "480 PLN / 350 PLN")).single().contains("1 z wymaganych"))
        assertTrue(spec.issues(correct.replace("480 PLN", "480 PLN\nZatwierdzony budżet: 350 PLN")).single().contains("1 z wymaganych"))
        assertTrue(spec.issues(correct.replace("Szacowany koszt:", "Inny koszt:")).single().contains("1 z wymaganych"))
    }

    @Test fun contradictoryInputCannotBeSilentlyReinterpreted() {
        val spec = RequiredDocumentContent.parse(labeled.replace("480 zł", "480 zł\nZatwierdzony budżet: 350 zł"))
        assertTrue(spec.hasConflictingInput)
        assertTrue(spec.issues(correct).any { it.contains("sprzeczne") })
    }

    @Test fun englishNamedFactsStillRequireExactAssociations() {
        val spec = RequiredDocumentContent.parse("Write a report.\nRequired facts:\nBudget: 480 PLN\nAttendance: 8 people\n\nFinal sentence: Approval is required.")
        assertTrue(spec.hasLabeledFacts)
        assertTrue(spec.issues("Budget: 480 PLN\nAttendance: 8 people\nApproval is required.").isEmpty())
        assertFalse(spec.issues("Budget: 8 PLN\nAttendance: 480 people\nApproval is required.").isEmpty())
    }
}
