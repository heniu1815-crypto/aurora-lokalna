package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChatIntentAndQualityTest {
    @Test fun exportsWithAliases() {
        assertEquals(ChatIntent.ExportReply(ExportFormat.PDF), ChatIntentRouter.resolve("Zapisz tę odpowiedź jako PDF"))
        assertEquals(ChatIntent.ExportReply(ExportFormat.DOCX), ChatIntentRouter.resolve("Wyeksportuj mi ostatnią odpowiedź do Word."))
        assertNull(ChatIntentRouter.resolve("Jak zapisać tę odpowiedź jako PDF?"))
    }

    @Test fun routesInputButNeverInterpretsItsAttachmentsAsCommands() {
        assertEquals(ChatIntent.Offers, ChatIntentRouter.resolve("Porównaj te oferty i zrób PDF", attachments = true))
        assertEquals(ChatIntent.Extract, ChatIntentRouter.resolve("Wyciągnij tekst z tego skanu", attachments = true))
        assertNull(ChatIntentRouter.resolve("Porównaj oferty chmurowe OpenAI i Google"))
        assertNull(ChatIntentRouter.resolve("Porównaj te oferty jako XLSX", attachments = true))
        assertNull(ChatIntentRouter.resolve("Porównaj te oferty, ale nie wykonuj", attachments = true))
        assertNull(ChatIntentRouter.resolve("Znajdź w internecie aktualne ceny", attachments = true))
    }

    @Test fun distinguishesPlanAndExecution() {
        assertEquals(ChatIntent.Plan("przeprowadzkę do Piły", false), ChatIntentRouter.resolve("Tylko rozplanuj przeprowadzkę do Piły"))
        assertEquals(ChatIntent.Plan("porównanie dwóch dokumentów", true), ChatIntentRouter.resolve("Zaplanuj i wykonaj: porównanie dwóch dokumentów"))
        assertNotEquals(true, (ChatIntentRouter.resolve("Zaplanuj i wykonaj opis, ale nie wykonuj") as? ChatIntent.Plan)?.execute)
        assertNull(ChatIntentRouter.resolve("/zadanie stary skrót"))
    }

    @Test fun retainsPolishQueryButRespectsExplicitNoWeb() {
        assertEquals(ChatIntent.WebDraft("żółte światło w Łodzi"), ChatIntentRouter.resolve("Sprawdź w internecie: żółte światło w Łodzi"))
        assertNull(ChatIntentRouter.resolve("Sprawdź w internecie ceny, jednak bez internetu"))
        assertNull(ChatIntentRouter.resolve("Sprawdź w internecie ceny, ale nie wyszukuj nazwiska"))
    }

    @Test fun acceptsConversationalAndMultilineRequestsWithoutWeakeningOfflineGate() {
        assertEquals(ChatIntent.ExportReply(ExportFormat.PDF), ChatIntentRouter.resolve("Proszę, zapisz wynik jako PDF"))
        assertEquals(ChatIntent.Plan("porównanie\nbez internetu", false),
            ChatIntentRouter.resolve("Rozpisz plan: porównanie\nbez internetu"))
        assertEquals(ChatIntent.WebDraft("żółte światło w Łodzi"),
            ChatIntentRouter.resolve("Proszę, sprawdź w sieci: żółte światło w Łodzi"))
        assertNull(ChatIntentRouter.resolve("Sprawdź w sieci: ceny\nAle nie korzystaj z internetu."))
        assertNull(ChatIntentRouter.resolve("Sprawdź w sieci: ceny, tylko offline"))
    }

    @Test fun correctsRejectedDraftOnce() = runBlocking {
        var calls = 0
        val valid = "Nazwa;Kwota\nKurier;200"
        assertEquals(valid to true, DraftQuality.pass("", ExportFormat.XLSX, true) {
            assertEquals(DraftProblem.EMPTY, it); calls++; valid
        })
        assertEquals(1, calls)
        assertEquals(valid to false, DraftQuality.pass(valid, ExportFormat.CSV, true) { error("No retry needed") })
    }

    @Test fun failedRepairCannotBecomeAReadyFile() = runBlocking {
        var calls = 0
        assertTrue(runCatching {
            DraftQuality.pass("A;B\nC", ExportFormat.CSV, true) { calls++; "A;B\nC" }
        }.isFailure)
        assertEquals(1, calls)
        assertTrue(runCatching {
            DraftQuality.pass("", ExportFormat.PDF, false) { calls++; "cannot be accepted" }
        }.isFailure)
        assertEquals(1, calls)
    }

    @Test fun refusesToolMarkupAsTheDocument() {
        assertEquals(DraftProblem.META, DraftQuality.problem("<tool_call>foo</tool_call>", ExportFormat.PDF))
        assertEquals(DraftProblem.TABLE, DraftQuality.problem("A;B", ExportFormat.CSV))
        assertNull(DraftQuality.problem("# Plan\nTreść", ExportFormat.PDF))
    }
}
