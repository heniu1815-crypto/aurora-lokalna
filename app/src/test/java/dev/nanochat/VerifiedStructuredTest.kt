package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VerifiedStructuredTest {
    private fun prompt(id: String) = OfflineModelBenchmark.cases.single { it.id == id }.prompt
        .substringAfter("bez internetu i bez narzędzi. ")
    private fun verifiedChat(text: String): String {
        val chat = Session()
        assertTrue(VerifiedChatReply.submit(chat, text))
        assertEquals(VerifiedChatReply.MARKER, chat.messages.last().tool)
        return chat.messages.last().text
    }
    private fun json(raw: String) = StrictJson.parse(raw)
    @Test fun casePreservesZerosAndHonorsBothSortKeys() {
        val p = prompt("kolejnosc")
        assertEquals("""["003","010","007"]""", verifiedChat(p))
        assertEquals("""["010","003","007"]""", verifiedChat(p.replace("rosnąco po kodzie", "malejąco po kodzie")))
        assertEquals("""["007","003","010"]""", verifiedChat(p.replace("malejąco po liczbie", "rosnąco po liczbie")))
        assertEquals("""["002","003","010"]""", verifiedChat(p.replace("z liczbą 0", "z liczbą 2").replace("malejąco po liczbie", "rosnąco po liczbie")))
    }
    @Test fun refusesUnrecognizedRulesDuplicateIdsAndMixedInput() {
        val p = prompt("kolejnosc")
        assertNull(VerifiedStructured.answer(p + " Pomijaj kody z cyfrą 3."))
        assertNull(VerifiedStructured.answer(p.replace("010", "007")))
        assertNull(VerifiedStructured.answer(p.replace("(003, 5)", "(003, 5), x")))
        assertNull(VerifiedStructured.answer(p.replace("rosnąco po kodzie", "rosnąco po nazwie")))
    }
    @Test fun matchesIndependentReferenceAcrossMixedRecordOrder() {
        val rng = java.util.Random(940183L)
        repeat(96) {
            val codes = (0..20).shuffled(rng).take(4).map { it.toString().padStart(3, '0') }
            val nums = List(4) { rng.nextInt(7) - 3 }
            val doc = prompt("kolejnosc").replace("(007, 2), (010, 5), (003, 5), (002, 0)",
                codes.zip(nums).joinToString(", ") { (id, value) -> "($id, $value)" })
            val distinctDescendingNumbers = nums.filter { it != 0 }.distinct().sortedDescending()
            val expected = distinctDescendingNumbers.flatMap { v -> codes.indices.filter { nums[it] == v }.map { codes[it] }.sorted() }
            val actual = checkNotNull(VerifiedStructured.answer(doc))
            assertEquals(JsonValue.Arr(expected.map { JsonValue.Str(it) }), json(actual))
        }
    }
    @Test fun eachFieldUsesItsOwnEvidenceAndExplicitUnknownOverridesKnownValue() {
        val p = prompt("zmiana-zrodla")
        val expected = json("""{"termin":"15 grudnia","osoba":"Ewa","godzina":null,"zrodla":{"termin":"B","osoba":"A","godzina":"B"}}""")
        assertEquals(expected, json(verifiedChat(p)))
        val altered = p.replace("właściciel Ewa.", "właściciel Ada; godzina 05:30.")
            .replace("15 grudnia", "29 listopada")
        val differentExpected = json("""{"termin":"29 listopada","osoba":"Ada","godzina":null,"zrodla":{"termin":"B","osoba":"A","godzina":"B"}}""")
        assertEquals(differentExpected, json(verifiedChat(altered)))
        val swap = p.replace("właściciel bez zmian", "właściciel Jan")
        assertEquals(json("""{"termin":"15 grudnia","osoba":"Jan","godzina":null,"zrodla":{"termin":"B","osoba":"B","godzina":"B"}}"""),
            json(verifiedChat(swap)))
    }
    @Test fun doesNotInventEvidenceForOmissionConflictOrInconsistentDirective() {
        val p = prompt("zmiana-zrodla")
        assertNull(VerifiedStructured.answer(p.replace("; godziny nie ustalono", "")))
        assertNull(VerifiedStructured.answer(p.replace("godziny nie ustalono", "godzina 08:30")))
        assertNull(VerifiedStructured.answer(p.replace("termin 15 grudnia", "termin 15 grudnia, termin 18 grudnia")))
        assertNull(VerifiedStructured.answer(p.replace("Priorytet B", "Priorytet A")))
    }
    @Test fun checkRunScoresStructuredRulesButRawEnvelopeDoesNotEnableTools() {
        for (id in listOf("kolejnosc", "zmiana-zrodla")) {
            val case = OfflineModelBenchmark.cases.single { it.id == id }
            assertNull(VerifiedCalculation.answer(case.prompt))
            val local = requireNotNull(OfflineModelBenchmark.verifiedTrial(OfflineModelBenchmark.Query(case.prompt)))
            assertEquals(OfflineModelBenchmark.Outcome.PASS, OfflineModelBenchmark.score(id, local))
        }
    }
    @Test fun engineFailureReportKeepsCategoriesWithoutOriginalErrorContent() = runBlocking {
        val report = OfflineModelBenchmark.run(elapsedRealtimeMs = { 0 }, classifyFailure = { OfflineModelBenchmark.Failure.QUOTA }) {
            throw IllegalStateException("private-test-payload")
        }
        assertEquals(12, report.trials.count { it.failure == OfflineModelBenchmark.Failure.QUOTA })
        val shown = OfflineBenchmarkPresentation.text(report, "AICore", "Nano", "Test")
        assertTrue(shown.contains("limit użycia modelu (12)"))
        assertFalse(shown.contains("private-test-payload"))
    }
}
