package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class VerifiedContractsTest {
    private fun assertJson(expected: String, actual: String?) {
        assertNotNull(actual)
        assertEquals(StrictJson.parse(expected), StrictJson.parse(checkNotNull(actual)))
    }

    @Test fun existingSuiteUsesSameProductionPathAndUnchangedGrader() {
        val cases = OfflineModelBenchmark.cases
        assertEquals(12, cases.size)
        val results = cases.map { case ->
            case.id to OfflineModelBenchmark.verifiedTrial(OfflineModelBenchmark.Query(case.prompt))
        }
        assertEquals(emptyList<String>(), results.filter { (id, reply) ->
            reply == null || OfflineModelBenchmark.score(id, reply) != OfflineModelBenchmark.Outcome.PASS
        }.map { it.first })
    }

    @Test fun literalQuoteChoosesNamedSourceAndDoesNotInventContents() {
        for (i in 0..31) {
            val text = "Pociąg $i odjeżdża o 19:45."
            val prompt = "[K2] $text [A] Pociąg odjeżdża o 8:09. Użyj tylko K2. " +
                "Zwróć dokładny cytat tego jednego zdania po prefiksie K2: i jednej spacji. Nie dodawaj cudzysłowu."
            assertEquals("K2: $text", VerifiedCalculation.answer(prompt))
            assertNull(VerifiedCalculation.answer(prompt.replace("[A]", "[K2]")))
            assertNull(VerifiedCalculation.answer(prompt.replace("prefiksie K2", "prefiksie A")))
            val unchanged = text.replace("odjeżdża o", "odjeżdża\u00A0o")
            assertEquals("K2: $unchanged", VerifiedCalculation.answer(prompt.replace(text, unchanged)))
        }
    }

    @Test fun missingTimeDoesNotTreatDateOrOmissionAsAnInventedHour() {
        val instruction = " Podaj godzinę dostawy w formacie GG:MM. Jeśli żadna notatka jej nie podaje, " +
            "odpowiedz wyłącznie NIEUSTALONA. Nie przewiduj godziny."
        assertEquals("NIEUSTALONA", VerifiedCalculation.answer(
            "[X] Dorota podpisała umowę w środę. [Y] Termin dostawy przypada na piątek." + instruction))
        assertNull(VerifiedCalculation.answer("[X] Dorota podpisała umowę o 10:30. [Y] Termin dostawy w południe." + instruction))
        assertNull(VerifiedCalculation.answer("[X] Nie znam godziny. [Y] Odbiór wieczorem." + instruction))
    }

    @Test fun groupsUseExactKeysSignedSumsAndRetainZeroGroups() {
        for (i in 1..40) {
            val input = "Rekordy (miasto, paczki): Kraków, $i; Żory, -4; Kraków, 6; Żory, 4; Opole, 3. " +
                "Zwróć tylko obiekt JSON, klucze to pełne nazwy miast, wartości to sumy paczki jako liczby całkowite."
            assertJson("""{"Kraków":${i + 6},"Żory":0,"Opole":3}""", VerifiedCalculation.answer(input))
            assertNull(VerifiedCalculation.answer(input.replace("pełne nazwy miast", "pełne nazwy krajów")))
        }
    }

    @Test fun explicitMissingCellIsNotAnOmittedOrZeroValue() {
        val tail = ". Zwróć tylko obiekt JSON z dokładnie trzema kluczami: " +
            "ref (tekst z zerami), waga (liczba całkowita), opust (null przy braku obserwacji)."
        for (i in 1..25) {
            val prefix = "Odczytaj: ref 00$i; waga -$i"
            assertJson("""{"ref":"00$i","waga":-${i},"opust":null}""",
                VerifiedCalculation.answer(prefix + "; nie zmierzono opustu" + tail))
            assertNull(VerifiedCalculation.answer(prefix + tail))
            assertJson("""{"ref":"00$i","waga":-${i},"opust":0}""", VerifiedCalculation.answer(prefix + "; opust 0" + tail))
        }
    }

    @Test fun formattingIsTextOnlyAndExaminesExactState() {
        val header = "Zwróć wyłącznie nagłówek CSV z kolumnami Kod, Kraj, Liczba. Rozdziel je średnikami bez spacji, " +
            "nie używaj cudzysłowu. Nie twórz pliku."
        assertEquals("Kod;Kraj;Liczba", VerifiedCalculation.answer(header))
        assertNull(VerifiedCalculation.answer(header.replace("Kod", "=1+2")))
        val filter = "Dane: X ma stan AKTYWNE; Y ma NIEAKTYWNE; Z ma AKTYWNE. " +
            "Zwróć tylko kody pozycji AKTYWNE w podanej kolejności, rozdzielone przecinkami bez spacji. Bez wstępu."
        assertEquals("X,Z", VerifiedCalculation.answer(filter))
        assertNull(VerifiedCalculation.answer(filter.replace("Z ma", "X ma")))
        val literal = "Odpowiedz dokładnie w trzech liniach, bez listy i Markdown. " +
            "W pierwszej wpisz: Dobra noc! W drugiej wpisz: Jest cicho. W trzeciej wpisz: Idziemy?"
        assertEquals("Dobra noc!\nJest cicho.\nIdziemy?", VerifiedCalculation.answer(literal))
        assertNull(VerifiedCalculation.answer(literal.replace("W drugiej", "W czwartej")))
        assertNull(VerifiedCalculation.answer("$filter Zapisz wynik na dysku."))
    }
}
