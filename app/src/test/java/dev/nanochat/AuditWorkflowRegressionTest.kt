package dev.nanochat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuditWorkflowRegressionTest {
    @Test fun queuedQuestionsAreAnsweredInOrderWithoutSkipping() = runBlocking {
        val dir = Files.createTempDirectory("aurora-audit-queue").toFile()
        try {
            val model = object : AgentModel {
                override suspend fun limit() = 8192
                override suspend fun count(system: String, text: String) = 256
                override suspend fun reply(system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit): String =
                    error("Deterministic answers should not use the model.")
            }
            val chat = Session()
            chat.add(Role.USER, "Oblicz 2 + 3")
            chat.queued += listOf("Oblicz 7 + 4", "Oblicz 38 - 9", "Oblicz 80 - 12")
            AgentLoop(model, Workspace(dir), {}, {}, {}).run(chat)
            assertEquals(listOf("5","11","29","68"), chat.messages.filter { it.role == Role.ASSISTANT }.map { it.text })
            assertTrue(chat.queued.isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun turningRecallOffStopsReuseWithinTheSameToolTask() = runBlocking {
        val dir = Files.createTempDirectory("aurora-audit-recall").toFile()
        try {
            var enabled = true
            val inputs = mutableListOf<String>()
            val uses = mutableListOf<Boolean>()
            val secret = "Jednorazowy syntetyczny fakt 281."
            val model = object : AgentModel {
                override suspend fun limit() = 8192
                override suspend fun count(system: String, text: String) = 256
                override suspend fun reply(system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit): String {
                    inputs += text
                    if (inputs.size == 1) {
                        enabled = false
                        return """<tool>{"name":"list_files"}</tool>"""
                    }
                    return "Gotowe."
                }
            }
            val chat = Session()
            chat.add(Role.USER, "Pokaż zawartość")
            AgentLoop(model, Workspace(dir), {}, {}, {}, recall = { listOf(secret) },
                onRecallUsed = { uses += it }, canRecall = { enabled }).run(chat)
            assertEquals(2, inputs.size)
            assertTrue(inputs[0].contains(secret))
            assertFalse(inputs[1].contains(secret))
            assertEquals(listOf(true, false), uses)
        } finally { dir.deleteRecursively() }
    }

    @Test fun everyNamedCompletionNeedsItsOwnReceipt() = runBlocking {
        val justOne = listOf(ResultCheck.Proof(ResultCheck.Operation.FILE, "ok.pdf"))
        val drafts = listOf("Zapisałam plik ok.pdf. Zapisałam plik inny.pdf.",
            "Zapisałam plik `ok.pdf`; zapisałam plik `inny.pdf`.",
            "Zapisałam plik ok.pdf i inny.pdf.")
        for (draft in drafts) {
            val checked = ResultCheck.review("Zapisz PDF", draft, justOne) { _, _, _ -> "KEEP" }
            assertTrue(checked.unresolved)
            assertFalse(checked.text.startsWith("Zapisałam"))
        }
        val both = justOne + ResultCheck.Proof(ResultCheck.Operation.FILE, "inny.pdf")
        for (draft in drafts) {
            assertFalse(ResultCheck.review("Zapisz PDF", draft, both) { _, _, _ -> "KEEP" }.unresolved)
        }
    }

    @Test fun evidenceListIsNotACompletedSynthesis() {
        assertTrue(MissionDraftCompleteness.needsSynthesis("Odpowiedz na podstawie źródeł.", true))
        assertTrue(MissionDraftCompleteness.needsSynthesis("Podaj wnioski z porównania.", false))
        assertTrue(MissionDraftCompleteness.needsSynthesis("Najlepszy wariant dla mnie.", true))
        assertFalse(MissionDraftCompleteness.needsSynthesis("Wypisz tylko cytaty ze źródeł.", true))
        assertFalse(MissionDraftCompleteness.needsSynthesis("Pokaż dane.", false))
    }

    @Test fun encryptedVaultRestoresFactoryAndRedoWithoutOverwriting() {
        val a = Files.createTempDirectory("aurora-audit-vault-a").toFile()
        val b = Files.createTempDirectory("aurora-audit-vault-b").toFile()
        fun paths(root: java.io.File) = java.io.File(root, "files").apply { mkdirs() } to java.io.File(root, "private").apply { mkdirs() }
        try {
            val (oldFiles, oldPrivate) = paths(a)
            val (newFiles, newPrivate) = paths(b)
            val projects = ProjectStore(oldFiles)
            val custom = projects.create("Test")
            val recipe = checkNotNull(FactoryRequests.readyRecipe("porównywarka ofert"))
            val revised = FactoryProgram.parse(recipe.encoded.replace("\"asc\"", "\"desc\""))
            val defaults = FactoryStore(projects.workspace(ProjectStore.DEFAULT).root)
            val named = FactoryStore(projects.workspace(custom.id).root)
            val original = defaults.approve(recipe, null)
            val raw = "Oferta;Sklep;Cena;Dostawa\nX;A;100;21\nY;B;100;20"
            val reworked = defaults.edit(original, raw, "220", FactoryLayout("Panel", false, "Łącznie"))
            val withRedo = defaults.undo(defaults.approve(revised, reworked))
            val namedDoc = named.approve(recipe, null)
            val password = "test-audyt-aurora".toCharArray()
            val out = ByteArrayOutputStream()
            ProVault(oldFiles, oldPrivate).export(out, password.copyOf())
            val archive = out.toByteArray()
            val destination = ProVault(newFiles, newPrivate)
            assertTrue(destination.restore(ByteArrayInputStream(archive), password.copyOf()) >= 3)
            val receiver = FactoryStore(ProjectStore(newFiles).workspace(ProjectStore.DEFAULT).root)
            val received = receiver.load(withRedo.id)
            assertEquals(withRedo, received)
            assertEquals(revised, receiver.redo(received).recipe)
            assertEquals(namedDoc, FactoryStore(ProjectStore(newFiles).workspace(custom.id).root).load(namedDoc.id))
            assertTrue(runCatching { destination.restore(ByteArrayInputStream(archive), password.copyOf()) }.isFailure)
            assertEquals(raw, receiver.load(withRedo.id).input)
            val deserialized = receiver.load(withRedo.id)
            assertEquals("Panel", deserialized.layout.title)
            assertEquals("220", deserialized.budget)
        } finally {
            a.deleteRecursively(); b.deleteRecursively()
        }
    }
}
