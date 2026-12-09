package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class GgufBenchmarkTest {
    @Test fun computesRatesFromNativeEventsRatherThanStreamCallbacks() {
        val s = GgufPhaseStats.fromNative(longArrayOf(100, 2_000_000_000, 95, 4_000_000_000))!!
        assertEquals(50.0, s.prefillRate!!, 0.0001)
        assertEquals(23.75, s.decodeRate!!, 0.0001)
        assertNull(GgufPhaseStats.fromNative(longArrayOf(1, 0, 0, 0))!!.decodeRate)
        assertNull(GgufPhaseStats.fromNative(longArrayOf(1, -1, 0, 0)))
        assertNull(GgufPhaseStats.fromNative(longArrayOf(1, 0)))
    }
    @Test fun kernelsMustWinBothTrialsWithSameTextAndMeaningfulSample() {
        val samples = GgufBenchProtocol.kernelOrder.map {
            GgufBenchProtocol.Sample(it, GgufPhaseStats(64, 1_000_000_000, 95,
                if (it.experimental) 1_600_000_000 else 2_000_000_000), 200L,"same")
        }
        assertTrue(GgufBenchProtocol.qualifyKernels(samples))
        assertFalse(GgufBenchProtocol.qualifyKernels(samples.mapIndexed { i,s -> if (i == 2) s.copy(digest="different") else s }))
        assertFalse(GgufBenchProtocol.qualifyKernels(samples.mapIndexed { i,s ->
            if (i == 2) s.copy(phases=s.phases.copy(decodeNs=1_900_000_000)) else s }))
    }

    @Test fun sequencePairsAndFlagsNondeterministicOrEarlyOutput() {
        assertEquals(listOf(true,false,false,true), GgufBenchProtocol.order.map { it.persistent })
        fun report(vararg counts: Long, different: Boolean = false): String =
            GgufBenchProtocol.summarize(GgufBenchProtocol.order.mapIndexed { i,m ->
                GgufBenchProtocol.Sample(m, GgufPhaseStats(61,1_000_000_000,counts[i],2_000_000_000),
                    200L, if (different) i.toString() else "same")
            })
        assertTrue(report(95,95,95,95).contains("były takie same"))
        assertTrue(report(95,95,95,95,different=true).contains("Odpowiedzi się różniły"))
        assertTrue(report(5,95,95,95).contains("Nierówne lub zbyt krótkie"))
    }
}
