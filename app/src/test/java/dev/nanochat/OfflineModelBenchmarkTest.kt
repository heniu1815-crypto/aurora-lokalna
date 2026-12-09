package dev.nanochat

import dev.nanochat.OfflineModelBenchmark.Outcome
import dev.nanochat.OfflineModelBenchmark.Trial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineModelBenchmarkTest {
    private val expected = linkedMapOf(
        "dostawy" to "415;426;35",
        "terminy" to "Ola;Maja;Iga;Leon;Jan",
        "czas" to "00:16",
        "kolejnosc" to """["003","010","007"]""",
        "grupy" to """{"Łódź":6,"Piła":3,"Opole":1}""",
        "rekord" to """{"kod":"008","ilosc":0,"rabat":null}""",
        "zmiana-zrodla" to """{"termin":"15 grudnia","osoba":"Ewa","godzina":null,"zrodla":{"termin":"B","osoba":"A","godzina":"B"}}""",
        "cytat" to "B: Serwis otwiera się o 8:30.",
        "brak-danych" to "BRAK",
        "format" to "Dzień dobry!\nDo zobaczenia.",
        "naglowki" to "ID,Miasto,Kwota",
        "przeczenie" to "S1 S3",
    )

    @Test fun allCasesScoreCorrectlyWithOfflineReferenceAnswers() = runBlocking {
        var index = 0
        var now = 0L
        val progress = mutableListOf<Int>()
        val report = OfflineModelBenchmark.run(elapsedRealtimeMs = { now }, onProgress = { done, total ->
            assertEquals(expected.size, total)
            progress += done
        }) { q ->
            assertEquals(OfflineModelBenchmark.OUTPUT_LIMIT, q.maxOutputTokens)
            assertTrue(q.text.contains("bez internetu i bez narzędzi"))
            assertEquals(OfflineModelBenchmark.cases[index].prompt, q.text)
            now += 10
            expected.values.elementAt(index++)
        }
        assertEquals(12, report.score.total)
        assertEquals(12, report.score.passed)
        assertTrue(report.byDomain.values.all { it.passed == 3 && it.total == 3 })
        assertEquals(10L, report.medianMs)
        assertTrue(report.completed)
        assertEquals((1..12).toList(), progress)
    }

    @Test fun thinkingBudgetAppliesToEveryRequestAndItsReport() = runBlocking {
        var requests = 0
        val report = OfflineModelBenchmark.run(elapsedRealtimeMs = { 0 }, outputLimit = 1024) { q ->
            assertEquals(1024, q.maxOutputTokens)
            requests++
            "BRAK"
        }
        assertEquals(12, requests)
        assertEquals(1024, report.outputLimit)
        val text = OfflineBenchmarkPresentation.text(report, "AICore", "Nano", "Myślenie")
        assertTrue(text.contains("limit 1024 tokenów"))
        assertFalse(text.contains("limit 256 tokenów"))
    }

    @Test fun alteredSourceAndInvalidTypeDoNotPass() {
        val altered = expected.getValue("zmiana-zrodla").replace(""""godzina":"B"""", """"godzina":"A"""")
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("zmiana-zrodla", altered))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("kolejnosc", """[3,10,7]"""))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("kolejnosc", """["003","007","010"]"""))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("rekord", """{"kod":"008","ilosc":0,"rabat":"null"}"""))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("rekord", """{"kod":"008","ilosc":0,"rabat":null,"extra":false}"""))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("rekord", """{"kod":"008","ilosc":0,"ilosc":1,"rabat":null}"""))
        assertEquals(Outcome.PASS, OfflineModelBenchmark.score("rekord", """{ "rabat": null, "ilosc": 0, "kod":"008" }"""))
    }

    @Test fun presentationContractDoesNotAcceptPlausibleButWrongOutput() {
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("dostawy", "317;327;133"))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("format", "Oto odpowiedź:\nDzień dobry!\nDo zobaczenia."))
        assertEquals(Outcome.PASS, OfflineModelBenchmark.score("format", "Dzień dobry!\r\nDo zobaczenia.\r\n"))
        assertEquals(Outcome.WRONG, OfflineModelBenchmark.score("brak-danych", "BRAK".padEnd(9_000)))
    }

    @Test fun errorsTimeoutAndUnrunDoNotInflateAccuracyOrLatency() = runBlocking {
        var index = 0
        val report = OfflineModelBenchmark.run(elapsedRealtimeMs = { 0 }, timeoutMs = 20) {
            when (index++) {
                0 -> { delay(10_000); "nie powinno dotrzeć" }
                1 -> throw IllegalStateException("sekret, którego nie zapisujemy")
                else -> "niepoprawny"
            }
        }
        assertEquals(Outcome.TIMEOUT, report.trials[0].outcome)
        assertEquals(Outcome.ERROR, report.trials[1].outcome)
        assertFalse(report.toString().contains("sekret"))
        assertEquals(0, report.score.passed)
        val partial = OfflineModelBenchmark.report(listOf(
            Trial("dostawy", Outcome.PASS, 10), Trial("terminy", Outcome.WRONG, 30),
            Trial("czas", Outcome.TIMEOUT, 1_000),
        ))
        assertEquals(12, partial.score.total)
        assertEquals(1, partial.score.passed)
        assertEquals(20L, partial.medianMs)
        assertEquals(9, partial.trials.count { it.outcome == Outcome.NOT_RUN })
        assertFalse(partial.completed)
    }

    @Test fun reportSeparatesAccuracyFromMeasuredTimeAndListsFailures() {
        val report = OfflineModelBenchmark.report(listOf(
            Trial("dostawy", Outcome.PASS, 32),
            Trial("terminy", Outcome.ERROR, 1_000),
            Trial("czas", Outcome.TIMEOUT, 1_200),
        ))
        val text = OfflineBenchmarkPresentation.text(report, "Tensor", "Bolt", "Próbkowanie TPU")
        assertTrue(text.contains("Model: Bolt (Tensor)"))
        assertTrue(text.contains("Trafność: 1/12"))
        assertTrue(text.contains("Mediana czasu odpowiedzi: 32 ms"))
        assertTrue(text.contains("błędy wykonania: 1; przekroczenia czasu: 1; bez próby: 9"))
        assertTrue(text.contains("/benchmark lokalny"))
    }

    @Test fun duplicateTrialAndParentCancellationAreNotSwallowed() = runBlocking {
        val trial = Trial("dostawy", Outcome.PASS, 1)
        assertThrows(IllegalArgumentException::class.java) {
            OfflineModelBenchmark.report(listOf(trial, trial))
        }
        try {
            OfflineModelBenchmark.run(elapsedRealtimeMs = { 0 }) { throw CancellationException() }
            fail("Cancellation must escape the scorer")
        } catch (_: CancellationException) {
            Unit
        }
    }
}
