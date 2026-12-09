package dev.nanochat

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AuroraMemoryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun savesExplicitFactsAcrossInstancesAndForgetsThem() {
        val file = folder.root.resolve("memory/entries.json")
        val initial = AuroraMemory(file) { null }
        val coffee = initial.add("  Piję kawę bez cukru.  ")
        assertEquals(coffee.id, initial.add("PIJE KAWE BEZ CUKRU.").id)
        val reopened = AuroraMemory(file) { null }
        assertEquals(listOf(coffee), reopened.list())
        assertTrue(reopened.remove(coffee.id.uppercase()))
        assertFalse(reopened.remove(coffee.id))
        assertTrue(AuroraMemory(file) { null }.list().isEmpty())
    }

    @Test fun lexicalFallbackMatchesPolishWithOrWithoutDiacritics() {
        val memory = AuroraMemory(folder.root.resolve("entries.json")) { null }
        val printer = memory.add("Moja drukarka to Anycubic Kobra 2.")
        memory.add("Na śniadanie jem owsiankę.")
        assertEquals(printer, memory.search("Jakiej drukarki używam?").first().entry)
        assertTrue(memory.search("gradient przestrzenny").isEmpty())
    }

    @Test fun semanticMatchCanFindDifferentWordsAndPersistsIndex() {
        val file = folder.root.resolve("entries.json")
        val store = AuroraMemory(file) { text ->
            if (text.startsWith("Wolę") || text.startsWith("Samochód")) floatArrayOf(2f, 0f) else floatArrayOf(0f, 1f)
        }
        val fact = store.add("Wolę auto spalinowe.")
        store.add("Kupiłem klawiaturę.")
        val reopened = AuroraMemory(file) { text ->
            assertEquals("Samochód", text) // persisted entry vectors should not be recomputed.
            floatArrayOf(1f, 0f)
        }
        assertEquals(listOf(MemoryMatch(fact, true)), reopened.search("Samochód"))
    }

    @Test fun entriesCanBeReindexedAfterFallbackAndCleared() {
        val file = folder.root.resolve("entries.json")
        val first = AuroraMemory(file) { null }.add("Lubię auto.")
        val updated = AuroraMemory(file) { floatArrayOf(0f, 1f) }
        assertEquals(listOf(MemoryMatch(first, true)), updated.search("Samochód"))
        updated.clear()
        assertTrue(AuroraMemory(file) { null }.list().isEmpty())
    }

    @Test fun changingEmbeddingVersionRebuildsVectorsWithoutLosingFacts() {
        val file = folder.root.resolve("entries.json")
        val facts = AuroraMemory(file, "old") { floatArrayOf(1f, 0f) }
        val entry = facts.add("Lubię auto.")
        var rescanned = false
        val updated = AuroraMemory(file, "new") { input ->
            if (input == entry.text) rescanned = true
            floatArrayOf(0f, 1f)
        }
        assertEquals(listOf(MemoryMatch(entry, true)), updated.search("Samochód"))
        assertTrue(rescanned)
    }

    @Test fun tooLongInputDoesNotReplaceExistingEntries() {
        val memory = AuroraMemory(folder.root.resolve("entries.json")) { null }
        val before = memory.add("Piję herbatę.")
        val failure = runCatching { memory.add("x".repeat(AuroraMemory.MAX_TEXT + 1)) }
        assertTrue(failure.isFailure)
        assertEquals(listOf(before), memory.list())
    }
}
