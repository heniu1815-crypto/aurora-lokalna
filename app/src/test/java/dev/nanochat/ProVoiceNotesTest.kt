package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ProVoiceNotesTest {
    @Test fun noteRetainsPolishAndSourceTimes() {
        val parts = listOf(
            VoiceNotePart(3380, "Ceny miedzi spadły. Trzeba wysłać raport."),
            VoiceNotePart(66_002, "Nie trzeba kupować licencji. Zadzwoń do Asi.")
        )
        assertEquals(listOf("Trzeba wysłać raport.", "Zadzwoń do Asi."), ProVoiceNotes.actions(parts).map { it.text })
        val report = ProVoiceNotes.report(parts)
        assertTrue(report.contains("[01:06] Zadzwoń do Asi."))
        assertTrue(report.contains("[00:03] Ceny miedzi spadły."))
        assertTrue(report.contains("spadły"))
    }
    @Test fun summaryKeepsSourceOrderAndDeduplicates() {
        val parts = listOf("Oprawa koncertu.", "Niższa cena koncertu.", "Bar.", "Hotel.", "Kolacja.", "OPRAWA KONCERTU.")
            .mapIndexed { n, text -> VoiceNotePart(1000L * n, text) }
        val summary = ProVoiceNotes.summary(parts)
        assertEquals(4, summary.size)
        assertEquals(summary.sortedBy { it.startMillis }, summary)
        assertTrue(summary.none { it.startMillis == 5000L })
    }
    @Test fun ttsChunksBoundInputAndRespectSurrogates() {
        val raw = "ą".repeat(299) + "😀" + "ż".repeat(320)
        val chunks = ProVoiceNotes.speechChunks(raw)
        assertTrue(chunks.all { it.length <= 300 })
        assertTrue(chunks.none { Character.isHighSurrogate(it.last()) || Character.isLowSurrogate(it.first()) })
        assertEquals(raw, chunks.joinToString(""))
    }
}
