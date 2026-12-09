package dev.nanochat

import dev.nanochat.NanoThinkingProbe.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NanoThinkingProbeTest {
    @Test fun comparesMatchedModesAndKeepsOnlyMetrics() = runBlocking {
        var time = 0L
        var i = 0
        val report = NanoThinkingProbe.run(elapsedMs = { time }, classify = {
            NanoThinkingProbe.Failure(9, "Generowanie odpowiedzi")
        }) { v, signal ->
            time += 5
            signal(v.thinking, false)
            when (i++) {
                1 -> throw IllegalStateException("nie zapisuj surowego błędu")
                3 -> "nie zapisuj surowej odpowiedzi"
                4 -> ""
                else -> { time += 10; signal(false, true); time += 2; "00:16" }
            }
        }
        assertEquals(NanoThinkingProbe.variants, report.samples.map { it.variant })
        assertEquals(listOf(Status.MATCH, Status.ERROR, Status.MATCH, Status.WRONG, Status.EMPTY),
            report.samples.map { it.status })
        assertNull(report.samples.first().thoughtMs)
        assertEquals(5L, report.samples[1].thoughtMs)
        assertNull(report.samples[1].finalMs)
        assertEquals(15L, report.samples[2].finalMs)
        val rendered = report.render()
        assertTrue(rendered.contains("kod 9"))
        assertFalse(rendered.contains("nie zapisuj"))
        assertFalse(rendered.contains("00:16"))
    }

    @Test fun preservesSignalOnTimeoutAndStopsAtServiceLimit() = runBlocking {
        var i = 0
        val report = NanoThinkingProbe.run(elapsedMs = { 5 }, timeoutMs = 100, classify = {
            NanoThinkingProbe.Failure(4, "Limit usługi", stop = true)
        }) { _, signal ->
            if (i++ == 0) { signal(false, true); awaitCancellation() }
            error("limit")
        }
        assertEquals(listOf(Status.TIMEOUT, Status.ERROR), report.samples.map { it.status })
        assertEquals(0L, report.samples.first().finalMs)
        assertTrue(report.render().contains("pominięto"))
    }

    @Test fun selectedFixtureUsesItsOwnAnswerAndRejectsOtherIds() = runBlocking {
        assertNull(NanoThinkingProbe.fixture("prywatny tekst"))
        assertEquals("dostawy", NanoThinkingProbe.fixture("dostawy")?.id)
        val result = NanoThinkingProbe.run(elapsedMs = { 0 }, caseId = "dostawy",
            classify = { error("unexpected error") }) { _, _ -> "415;426;35" }
        assertTrue(result.samples.all { it.status == Status.MATCH })
        assertTrue(result.render("dostawy").contains("(dostawy)"))
        assertFalse(result.render("dostawy").contains("415;426;35"))
    }

    @Test fun showsOnlyKnownFailureIdentifierAndObservedStages() = runBlocking {
        val trace = NanoThinkingProbe.Stages()
        var i = 0
        val report = OfflineModelBenchmark.run(elapsedRealtimeMs = { 0 }) { q ->
            if (i++ == 0) {
                assertEquals("dostawy", q.caseId)
                trace.observe(true, false)
                trace.observe(false, false)
                trace.sdkCode = 5
                error("surowy błąd nie może trafić do raportu")
            }
            ""
        }
        val text = OfflineBenchmarkPresentation.text(report, "AICore", "Nano", "Test",
            mapOf("dostawy" to trace, "terminy" to NanoThinkingProbe.Stages()))
        assertTrue(text.contains("dostawy: błąd; sygnał myślenia: tak; sygnał odpowiedzi: nie; kod SDK: 5"))
        assertTrue(text.contains("/benchmark nano dostawy"))
        assertFalse(text.contains("/benchmark nano terminy"))
        assertFalse(text.contains("surowy błąd"))
    }

    @Test fun cancellationPropagatesRatherThanBecomingSdkError() {
        var classified = false
        try {
            runBlocking {
                NanoThinkingProbe.run(elapsedMs = { 0 }, classify = {
                    classified = true
                    NanoThinkingProbe.Failure(1, "błąd")
                }) { _, _ -> throw CancellationException("stop") }
            }
            fail("Oczekiwano anulowania")
        } catch (_: CancellationException) {
            assertFalse(classified)
        }
    }
}
