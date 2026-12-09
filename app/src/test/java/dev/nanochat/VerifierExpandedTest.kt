package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VerifierExpandedTest {
    private val naturalBasket = "Chcę kupić po jednej rzeczy: mikrofon, statyw i kartę. W A kosztują odpowiednio 199, 89 i 119 zł, a przesyłka ze sklepu to 19 zł. W B: 179, 109 i 139 zł, dostawa 40 zł. Wolno łączyć sklepy. Każdy sklep dolicza wysyłkę tylko raz. Mam 450 zł. Podaj dwa najtańsze zestawy, o ile mieszczą się w budżecie, z rozbiciem na ceny i wysyłkę. Bez internetu."

    @Test fun naturalPolishBasketIncludesFeesOnlyForUsedStores() {
        val chat = Session()
        assertTrue(VerifiedChatReply.submit(chat, naturalBasket))
        val answer = chat.messages.last()
        assertEquals(VerifiedChatReply.MARKER, answer.tool)
        val lines = answer.text.lines()
        assertTrue(lines[0].contains("426 zł z dostawą (A: 19 zł)"))
        assertTrue(lines[1].contains("446 zł z dostawą (A: 19 zł + B: 40 zł)"))
        assertEquals("Zostaje: 24 zł", lines[2])
    }

    @Test fun basketAgreesWithIndependentOracleAcross120PriceChanges() {
        val rng = java.util.Random(51029)
        repeat(120) {
            val a = List(3) { rng.nextInt(90) + 1 }
            val b = List(3) { rng.nextInt(90) + 1 }
            val da = rng.nextInt(40)
            val db = rng.nextInt(40)
            val bound = rng.nextInt(250) + 30
            val request = naturalBasket
                .replace("199, 89 i 119", "${a[0]}, ${a[1]} i ${a[2]}")
                .replace("179, 109 i 139", "${b[0]}, ${b[1]} i ${b[2]}")
                .replace("to 19 zł", "to $da zł").replace("dostawa 40 zł", "dostawa $db zł")
                .replace("Mam 450 zł", "Mam $bound zł")
            val possible = (0..7).map { mask ->
                val prices = (0..2).map { i -> if (((mask shr i) and 1) == 0) a[i] else b[i] }
                prices.sum() + when (mask) { 0 -> da; 7 -> db; else -> da + db }
            }.filter { it <= bound }.sorted()
            val answer = checkNotNull(VerifiedCalculation.answer(request))
            if (possible.isEmpty()) assertTrue(answer.contains("Żaden zestaw"))
            else {
                val lines = answer.lines()
                assertTrue(lines[0].contains(", ${possible[0]} zł z dostawą"))
                if (possible.size == 1) assertTrue(lines[1].contains("brak drugiego"))
                else assertTrue(lines[1].contains(", ${possible[1]} zł z dostawą"))
                assertEquals("Zostaje: ${bound - possible[0]} zł", lines[2])
            }
        }
    }

    @Test fun basketOptsOutOnAmbiguousPricePairsAndAdditionalRules() {
        assertNull(VerifiedCalculation.answer(naturalBasket + " Nie kupuj nic w A."))
        assertNull(VerifiedCalculation.answer(naturalBasket.replace("179, 109 i 139", "179 i 109")))
        assertNull(VerifiedCalculation.answer(naturalBasket.replace("dostawa 40 zł", "jeszcze 40 zł")))
        assertNull(VerifiedCalculation.answer(naturalBasket.replace("W B:", "W A:")))
        assertNull(VerifiedCalculation.answer(naturalBasket.replace("przesyłka ze sklepu to 19 zł", "rabat to 19 zł")))
    }

    @Test fun jsonProvenanceMustBeKeyedByFieldsAndHaveRecognizedLabels() = runBlocking {
        val request = "Zwróć wyłącznie poprawny JSON bez Markdown, z kluczami termin, osoba, godzina i zrodla. Termin ma być tekstem bez roku, godzina null, a zrodla to obiekt z tymi trzema kluczami i oznaczeniami A albo B."
        val draft = """{"termin":"15 grudnia","osoba":"Ewa","godzina":null,"zrodla":{"A":"Ewa","B":"15 grudnia"}}"""
        val correct = """{"termin":"15 grudnia","osoba":"Ewa","godzina":null,"zrodla":{"termin":"B","osoba":"A","godzina":"B"}}"""
        val initial = ResultCheck.review(request, draft, emptyList(), allowSemantic = false) { _, payload, _ ->
            assertTrue(payload.contains("źródło osobno dla każdego pola"))
            correct
        }
        assertEquals(correct, initial.text)
        assertTrue(initial.corrected)
        val unknownSource = ResultCheck.review(request, correct.replace("\"osoba\":\"A\"", "\"osoba\":\"C\""), emptyList(), allowSemantic = false) { _, _, _ -> "KEEP" }
        assertTrue(unknownSource.unresolved)
        assertTrue(unknownSource.text.contains("oznaczeniami"))
    }

    @Test fun logicChecksActualAdjacencyAndUniqueSolution() {
        val request = "Łamigłówka bez internetu. Pięć osób: Ola, Jan, Iga, Leon, Maja. Każda ma jeden inny termin w kolejności poniedziałek–piątek. Ola jest dokładnie dwa dni przed Igą. Jan jest bezpośrednio po Leonie. Maja jest przed Leonem. Iga nie jest w piątek. Podaj kolejność od poniedziałku do piątku. Sprawdź każdy warunek i wskaż, dlaczego rozwiązanie jest jedyne albo podaj drugi poprawny wariant, jeśli nie jest."
        val answer = checkNotNull(VerifiedCalculation.answer(request))
        assertTrue(answer.contains("poniedziałek: Ola, wtorek: Maja, środa: Iga, czwartek: Leon, piątek: Jan"))
        assertTrue(answer.contains("warunki spełnia 1"))
        assertTrue(checkNotNull(VerifiedCalculation.answer(request.replace("bezpośrednio po", "po"))).contains("Drugi wariant"))
        assertNull(VerifiedCalculation.answer(request + " Jan jedzie autobusem tylko w środy."))
    }
}
