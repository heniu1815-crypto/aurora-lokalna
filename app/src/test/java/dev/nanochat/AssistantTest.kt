package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantTest {
    @get:Rule val temp = TemporaryFolder()
    private fun workspace() = Workspace(temp.newFolder())
    private class ScriptedModel(
        val responses: MutableList<String>,
        val contextLimit: Int = 16000,
        val interrupt: Boolean = false,
    ) : AgentModel {
        val inputs = mutableListOf<String>()
        override suspend fun limit() = contextLimit
        override suspend fun count(system: String, text: String) = (system.length + text.length) / 4
        override suspend fun reply(system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit): String {
            inputs += text
            if (interrupt) throw CancellationException("Stopped")
            val response = if (system.startsWith("Summarize")) "Goal: write notes.md. Preserve the user's constraints and continue remaining work."
                else responses.removeAt(0)
            onChunk(response)
            return response
        }
    }
    private fun call(json: String) = "<tool>$json</tool>"
    private fun loop(model: AgentModel, w: Workspace, turns: Int = 12, checkpoint: () -> Unit = {}) =
        AgentLoop(model, w, checkpoint, {}, {}, turns)

    @Test fun persistentHistoryRetainsToolsSummaryAndPendingQueue() {
        val store = SessionStore(temp.newFolder())
        val s = Session(title = "Trip")
        s.add(Role.USER, "Make a plan")
        s.add(Role.ASSISTANT, call("{\"name\":\"list_files\"}"))
        s.add(Role.TOOL, "plan.md", "list_files")
        s.summary = "Planning a trip"; s.compactedThrough = 1; s.queued += "Keep it short"
        store.save(s)
        val restored = store.load(s.id)
        assertEquals(3, restored.messages.size)
        assertEquals("Planning a trip", restored.summary)
        assertEquals(listOf("Keep it short"), restored.queued)
        assertEquals(listOf(2L), restored.context().map { it.id })
        assertEquals("Trip", store.list().single().title)
        val fork = store.fork(restored, 0)
        assertNotEquals(s.id, fork.id)
        assertEquals("", fork.summary)
        assertEquals(1, fork.messages.size)
        assertEquals(3, store.load(s.id).messages.size)
        store.delete(fork.id)
        assertEquals(1, store.list().size)
    }

    @Test fun interruptedRunDoesNotReplayIncompleteActionAndKeepsQueuedInput() {
        val store = SessionStore(temp.newFolder())
        val s = Session(running = true)
        s.add(Role.ASSISTANT, "<action>{\"type\":\"timer\",\"seconds\":60}</action>")
        s.queued += "Actually two minutes"
        store.save(s)
        val restored = store.load(s.id)
        assertFalse(restored.running)
        assertNull(restored.messages.first().action)
        assertEquals(ActionState.Dismissed, restored.messages.first().actionState)
        assertEquals(Role.NOTICE, restored.messages.last().role)
        assertTrue(restored.messages.last().text.contains("przerwano"))
        assertEquals(1, restored.queued.size)
    }

    @Test fun workspaceRejectsEscapesSymlinksOverwritesAndOversizedFiles() {
        val w = workspace()
        for (name in listOf("../secret.md", "/tmp/secret.md", "sub/a.md", "a\\b.md", "notes.exe", "a\n.md")) {
            assertThrows(IllegalArgumentException::class.java) { w.write(name, "no") }
        }
        w.write("notes.md", "Original")
        assertThrows(IllegalArgumentException::class.java) { w.write("notes.md", "lost") }
        assertEquals("Original", w.read("notes.md"))
        assertThrows(IllegalArgumentException::class.java) { w.write("big.md", "x".repeat(MAX_DOCUMENT_BYTES + 1)) }
        val outside = temp.newFile("outside.md")
        java.nio.file.Files.createSymbolicLink(File(w.root, "link.md").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { w.read("link.md") }
    }

    @Test fun importsDoNotOverwriteAndEditsRequireUniqueMatch() {
        val w = workspace()
        assertEquals("note.md", w.import("note.md", "hello hello"))
        assertEquals("note-2.md", w.import("note.md", "second"))
        assertThrows(IllegalArgumentException::class.java) {
            w.execute(JSONObject("""{"name":"edit_file","path":"note.md","old_text":"hello","new_text":"bye"}"""))
        }
        val edit = w.execute(JSONObject("""{"name":"edit_file","path":"note-2.md","old_text":"second","new_text":"updated"}"""))
        assertEquals("second", w.read("note-2.md"))
        assertNotEquals("note-2.md", edit.artifact)
        assertEquals("updated", w.read(checkNotNull(edit.artifact)))
    }

    @Test fun readToolPagesWithoutLosingText() {
        val w = workspace(); w.write("long.md", "x".repeat(3100))
        val first = w.execute(JSONObject("""{"name":"read_file","path":"long.md"}"""))
        assertTrue(first.text.contains("offset=3000"))
        val second = w.execute(JSONObject("""{"name":"read_file","path":"long.md","offset":3000}"""))
        assertTrue(second.text.endsWith("x".repeat(100)))
    }

    @Test fun loopAutomaticallyWritesReadsAndFinishes() = runBlocking {
        val w = workspace(); val s = Session(); s.add(Role.USER, "Write a note, check it, then reply")
        val model = ScriptedModel(mutableListOf(
            call("""{"name":"write_file","path":"note.md","content":"# Hello\nWorld"}"""),
            call("""{"name":"read_file","path":"note.md"}"""), "Done: note.md"))
        var checkpoints = 0
        loop(model, w, checkpoint = { checkpoints++ }).run(s)
        assertEquals("# Hello\nWorld", w.read("note.md"))
        assertEquals(2, s.messages.count { it.role == Role.TOOL })
        assertTrue(model.inputs[1].contains("Utworzono note.md"))
        assertTrue(model.inputs[2].contains("World"))
        assertEquals("Done: note.md", s.messages.last().text)
        assertTrue(checkpoints >= 6)
    }

    @Test fun failedToolIsFedBackForCorrectionAndPhoneActionPauses() = runBlocking {
        val s = Session(); s.add(Role.USER, "Read missing file then set a timer")
        val model = ScriptedModel(mutableListOf(call("""{"name":"read_file","path":"missing.md"}"""),
            "<action>{\"type\":\"timer\",\"seconds\":60}</action>"))
        loop(model, workspace()).run(s)
        assertTrue(model.inputs[1].contains("Błąd narzędzia"))
        assertEquals(Action.Timer(60, ""), s.messages.last().action)
        assertEquals(ActionState.Pending, s.messages.last().actionState)
        assertEquals(2, model.inputs.size)
    }

    @Test fun boundedLoopAndCancellationStopFurtherTools() = runBlocking {
        val s = Session(); s.add(Role.USER, "Work")
        val model = ScriptedModel(MutableList(3) { call("""{"name":"list_files"}""") })
        loop(model, workspace(), turns = 2).run(s)
        assertEquals(2, model.inputs.size)
        assertTrue(s.messages.last().text.contains("Wstrzymano po 2 rundach"))
        val interrupted = Session(); interrupted.add(Role.USER, "Write")
        try { loop(ScriptedModel(mutableListOf(), interrupt = true), workspace()).run(interrupted); fail() }
        catch (_: CancellationException) { assertTrue(interrupted.messages.none { it.role == Role.TOOL }) }
    }

    @Test fun steeringEntersNextTurnAfterToolOutcome() = runBlocking {
        val s = Session(); s.add(Role.USER, "List files")
        val model = ScriptedModel(mutableListOf(call("""{"name":"list_files"}"""), "Finished first", "Followed next request"))
        var queued = false
        loop(model, workspace(), checkpoint = {
            if (!queued && s.messages.any { it.role == Role.TOOL && it.text != "Running…" }) {
                s.queued += "Then finish"; queued = true
            }
        }).run(s)
        assertFalse(model.inputs[1].contains("Then finish"))
        assertTrue(model.inputs[2].contains("Then finish"))
        assertTrue(s.queued.isEmpty())
    }

    @Test fun compactionPreservesFullTranscriptAndUsesSummaryInNextRequest() = runBlocking {
        val s = Session()
        repeat(12) { s.add(if (it % 2 == 0) Role.USER else Role.ASSISTANT, "Remember detail $it. ".repeat(30)) }
        val originals = s.messages.toList()
        val model = ScriptedModel(mutableListOf("Finished"), contextLimit = 2800)
        val agent = loop(model, workspace())
        agent.compact(s, true)
        assertTrue(s.summary.isNotBlank())
        assertEquals(originals, s.messages)
        assertTrue(s.context().size < originals.size)
        agent.run(s)
        assertTrue(model.inputs.any { it.contains("Earlier conversation summary:") })
    }

    @Test fun toolProtocolRejectsMultipleOrIncompleteCalls() {
        assertThrows(IllegalArgumentException::class.java) { parseTool("<tool>{\"name\":\"list_files\"}") }
        assertThrows(IllegalArgumentException::class.java) { parseTool(call("""{"name":"list_files"}""").repeat(2)) }
        assertNull(parseTool("Regular reply"))
        assertEquals("Working", assistantText("Working <tool>{\"name\":"))
    }

}
