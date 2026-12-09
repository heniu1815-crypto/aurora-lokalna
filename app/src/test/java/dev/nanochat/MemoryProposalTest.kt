package dev.nanochat

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class MemoryProposalTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun pendingDraftIsNeitherEmbeddedNorReturnedByRecallAfterRestart() {
        val file = folder.root.resolve("project/entries.json")
        val calls = mutableListOf<String>()
        val store = AuroraMemory(file) { input -> calls += input; floatArrayOf(1f, 0f) }
        val draft = store.propose("Pracuję w pomieszczeniu z lupą.", MemoryProposalSource.manual())
        assertTrue(calls.isEmpty())
        assertTrue(store.search("lupa").isEmpty())
        assertTrue(calls.isEmpty())
        val reopened = AuroraMemory(file) { input -> calls += input; floatArrayOf(1f, 0f) }
        assertEquals(listOf(draft), reopened.proposals())
        assertTrue(reopened.list().isEmpty())
        assertTrue(reopened.search("lupa").isEmpty())
        assertTrue(calls.isEmpty())
    }

    @Test fun approvalCommitsOnlyReviewedTextAndKeepsStructuredOrigin() {
        val file = folder.root.resolve("project/entries.json")
        val calls = mutableListOf<String>()
        val source = MemoryProposalSource.userMessage(UUID.randomUUID().toString(), 9L, truncated = true)
        val store = AuroraMemory(file) { text -> calls += text; null }
        val draft = store.propose("Pierwotna linia do wycięcia.", source)
        val accepted = store.approveProposal(draft.id, "Wolę monitor matowy.")
        assertEquals(listOf("Wolę monitor matowy."), calls)
        assertFalse(file.readText().contains("Pierwotna linia"))
        val reopened = AuroraMemory(file) { null }
        assertTrue(reopened.proposals().isEmpty())
        assertEquals(source, accepted.approvedSource)
        assertEquals(accepted, reopened.search("monitor").first().entry)
        assertEquals(source, reopened.list().single().approvedSource)
        assertThrows(IllegalStateException::class.java) { reopened.approveProposal(draft.id, "Powtórne zatwierdzenie.") }
    }

    @Test fun rejectDoesNotTouchApprovedEntriesOrExposeDraftInAnotherProject() {
        val a = AuroraMemory(folder.root.resolve("a/entries.json")) { null }
        val b = AuroraMemory(folder.root.resolve("b/entries.json")) { null }
        val approved = a.add("Taśma miernicza jest w szufladzie.")
        val draft = a.propose("Kompas leży na górnej półce.", MemoryProposalSource.manual())
        assertTrue(b.proposals().isEmpty())
        assertFalse(b.rejectProposal(draft.id))
        assertTrue(a.rejectProposal(draft.id))
        assertFalse(a.rejectProposal(draft.id))
        assertEquals(listOf(approved), a.list())
        assertTrue(a.search("kompas").isEmpty())
    }

    @Test fun invalidApprovalLeavesPendingAndClearRemovesBothKinds() {
        val file = folder.root.resolve("entries.json")
        val memory = AuroraMemory(file) { null }
        memory.add("Ustaw jasność ekranu.")
        val draft = memory.propose("Sprawdź połączenie przewodu.", MemoryProposalSource.manual())
        assertThrows(IllegalArgumentException::class.java) { memory.approveProposal(draft.id, "zły\u202E tekst") }
        assertEquals(listOf(draft), memory.proposals())
        memory.clear()
        val reopened = AuroraMemory(file) { null }
        assertTrue(reopened.list().isEmpty())
        assertTrue(reopened.proposals().isEmpty())
    }

    @Test fun legacyApprovedFileWithoutProposalFieldStillLoads() {
        val file = folder.root.resolve("entries.json")
        file.writeText("""{"schema":1,"embedding":"unversioned","entries":[{"id":"012345ab","text":"Lubię czarną kawę.","createdAt":3}]}""")
        val memory = AuroraMemory(file) { null }
        assertTrue(memory.proposals().isEmpty())
        assertEquals("Lubię czarną kawę.", memory.list().single().text)
        val draft = memory.propose(" Używam prostego szkicownika. ", MemoryProposalSource.manual())
        assertEquals(draft, memory.propose("Używam prostego szkicownika.", MemoryProposalSource.manual()))
        assertEquals(1, memory.list().size)
    }
}
