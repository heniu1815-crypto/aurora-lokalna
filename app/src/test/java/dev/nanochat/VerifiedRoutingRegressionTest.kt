package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class VerifiedRoutingRegressionTest {
    private fun prompt(id: String) = OfflineModelBenchmark.cases.single { it.id == id }.prompt
        .substringAfter("bez internetu i bez narzędzi. ")
    private fun chat(text: String): String {
        val session = Session()
        assertTrue("Should take verified chat path", VerifiedChatReply.submit(session, text))
        assertEquals(2, session.messages.size)
        assertEquals(text, session.messages.first().text)
        assertEquals(VerifiedChatReply.MARKER, session.messages.last().tool)
        return session.messages.last().text
    }
    @Test fun changingOnlyDeliveryChangesRanking() {
        val input = prompt("dostawy")
        assertEquals("415;426;35", chat(input))
        assertEquals("426;446;24", chat(input.replace("dostawa 9 zł", "dostawa 40 zł")))
        assertEquals("405;416;45", chat(input.replace("dostawa 19 zł", "dostawa 9 zł")))
    }
    @Test fun freshPricesAndBudgetsMatchIndependentEnumeration() {
        val rng = java.util.Random(618728)
        repeat(128) {
            val a = List(3) { rng.nextInt(180) + 10 }
            val b = List(3) { rng.nextInt(180) + 10 }
            val da = rng.nextInt(55)
            val db = rng.nextInt(55)
            val limit = rng.nextInt(450) + 70
            val input = prompt("dostawy")
                .replace("450 zł", "$limit zł")
                .replace("199 zł, 89 zł, 119 zł, dostawa 19 zł", "${a.joinToString(" zł, ")} zł, dostawa $da zł")
                .replace("179 zł, 109 zł, 139 zł, dostawa 9 zł", "${b.joinToString(" zł, ")} zł, dostawa $db zł")
            val candidates = (0..7).map { mask ->
                (0..2).sumOf { i -> if (((mask shr i) and 1) == 0) a[i] else b[i] } +
                    (if (mask != 7) da else 0) + (if (mask != 0) db else 0)
            }.filter { it <= limit }.sorted()
            val actual = checkNotNull(VerifiedCalculation.answer(input))
            if (candidates.size < 2) assertTrue(actual.startsWith("Nie ma dwóch"))
            else assertEquals("${candidates[0]};${candidates[1]};${limit - candidates[0]}", actual)
        }
    }

    @Test fun realDescriptivePromptBindsEachLabeledPriceToItsItem() {
        val text = "Masz budżet 450 zł. Porównaj koszyki i policz lokalnie dwa najtańsze zestawy, mieszając sklepy. " +
            "W każdym zestawie wybierz jeden mikrofon, jeden statyw i jedną kartę. Dolicz dostawę raz za każdy użyty sklep.\n" +
            "Sklep A: mikrofon 199 zł, statyw 89 zł, karta 119 zł, dostawa 19 zł.\n" +
            "Sklep B: statyw 109 zł, karta 139 zł, mikrofon 179 zł, dostawa 9 zł.\n" +
            "Ile zostanie z budżetu przy najtańszym zestawie?"
        val response = chat(text)
        assertTrue(response.contains("415 zł z dostawą"))
        assertTrue(response.contains("426 zł z dostawą"))
        assertTrue(response.contains("Zostaje: 35 zł"))
        assertNull(VerifiedCalculation.answer(text.replace("karta 139", "statyw 139")))
    }
    @Test fun budgetCalculationAbstainsOrRefusesFalsePrecision() {
        val input = prompt("dostawy")
        assertNull(VerifiedCalculation.answer(input + " Kupuj tylko na raty."))
        assertNull(VerifiedCalculation.answer(input.replace("dostawa 9 zł", "rabat 9 zł")))
        assertNull(VerifiedCalculation.answer(input.replace("Sklep B:", "Sklep A:")))
        assertTrue(chat(input.replace("dostawa 9 zł", "dostawa 9,50 zł")).contains("bez zaokrąglania"))
        assertTrue(chat(input.replace("450 zł", "419 zł")).contains("Nie ma dwóch"))
    }
    @Test fun correctAcrossDayBoundariesAndChangedInputs() {
        val input = prompt("czas")
        assertEquals("00:16", chat(input))
        assertEquals("23:16", chat(input.replace("23:48", "22:48")))
        assertEquals("23:11", chat(input.replace("23:48", "00:48").replace("Dodaj 47", "Odejmij 18").replace("odejmij 19", "odejmij 79")))
        assertNull(VerifiedCalculation.answer(input.replace("23:48", "24:48")))
        assertNull(VerifiedCalculation.answer(input + " Uwzględnij zmianę strefy czasowej."))
        assertNull(VerifiedCalculation.answer(input.replace("od wyniku", "od godziny początkowej")))
    }
    @Test fun doesNotClaimAnOrderWhenAmbiguousOrUnsatisfiable() {
        val input = prompt("terminy")
        assertEquals("Ola;Maja;Iga;Leon;Jan", chat(input))
        assertTrue(chat(input.replace("dwa dni", "jeden dzień")).contains("wariantów: 2"))
        assertTrue(chat(input.replace("dwa dni", "trzy dni")).startsWith("Brak rozwiązania"))
        assertNull(VerifiedCalculation.answer(input.replace("Igą", "Zosią")))
    }
    @Test fun benchmarkEnvelopeRemainsToolFreeUnlessExplicitlyRunningControl() {
        listOf("dostawy", "terminy", "czas").forEach { id ->
            val case = OfflineModelBenchmark.cases.single { it.id == id }
            assertNull(VerifiedCalculation.answer(case.prompt))
            val local = requireNotNull(OfflineModelBenchmark.verifiedTrial(OfflineModelBenchmark.Query(case.prompt)))
            assertEquals(OfflineModelBenchmark.Outcome.PASS, OfflineModelBenchmark.score(id, local))
        }
        assertNull(OfflineModelBenchmark.verifiedTrial(OfflineModelBenchmark.Query("Oblicz 10 + 3")))
    }
}
