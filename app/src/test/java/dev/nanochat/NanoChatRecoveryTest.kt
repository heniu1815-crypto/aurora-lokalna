package dev.nanochat

import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NanoChatRecoveryTest {
    private class Compute : RuntimeException()
    private fun recovery(timeout: Long = 12000, onRetry: () -> Unit = {}) =
        NanoChatRecovery({ it is Compute }, onRetry, timeout)

    @Test fun oneRetryOnlyAndNoPartialRetryOutput() = runBlocking {
        var retries = 0
        val gate = recovery { retries++ }
        val chunks = mutableListOf<String>()
        val answer = gate.reply({ it(" "); throw Compute() }, { "gotowe" }, { chunks.add(it) })
        assertEquals("gotowe", answer)
        assertEquals(listOf(" "), chunks)
        assertTrue(gate.recovered)
        assertTrue(runCatching { gate.reply({ throw Compute() }, { error("unexpected retry") }, {}) }
            .exceptionOrNull() is Compute)
        assertEquals(1, retries)
    }

    @Test fun noRetryAfterFinalTextOrOnOtherErrorsOrCancellation() = runBlocking {
        val gate = recovery { error("unexpected retry") }
        val streamed = mutableListOf<String>()
        assertTrue(runCatching { gate.reply({ it("Niepełny tekst"); throw Compute() }, { "" }, { streamed.add(it) }) }
            .exceptionOrNull() is Compute)
        assertEquals(listOf("Niepełny tekst"), streamed)
        val other = IllegalStateException("other SDK failure")
        val cancellation = CancellationException("stopped")
        for (error in listOf(other, cancellation)) {
            assertSame(error, runCatching { gate.reply({ throw error }, { "" }, {}) }.exceptionOrNull())
        }
        assertFalse(gate.recovered)
    }

    @Test fun healthyResponseKeepsStreamingAndStopDuringRetryStillStops() = runBlocking {
        val chunks = mutableListOf<String>()
        val gate = recovery()
        assertEquals("tak", gate.reply({ it("t"); it("tak"); "tak" }, { error("unexpected retry") }, { chunks.add(it) }))
        assertEquals(listOf("t", "tak"), chunks)
        assertFalse(gate.recovered)
        val stop = CancellationException("stopped in retry")
        val stopped = runCatching { gate.reply({ throw Compute() }, { throw stop }, {}) }.exceptionOrNull()
        assertTrue(stopped is CancellationException)
        assertEquals(stop.message, stopped?.message)
        assertFalse(gate.recovered)
    }

    @Test fun boundedRetryDoesNotTreatSilenceAsSuccess() = runBlocking {
        val timeoutGate = recovery(20)
        val first = Compute()
        assertSame(first, runCatching { timeoutGate.reply({ throw first }, { delay(10_000); "too late" }, {}) }
            .exceptionOrNull())
        assertFalse(timeoutGate.recovered)
        val emptyGate = recovery()
        assertSame(first, runCatching { emptyGate.reply({ throw first }, { " " }, {}) }.exceptionOrNull())
        assertFalse(emptyGate.recovered)
    }

    @Test fun recoveryNeverDispatchesToolsOrPhoneActions() = runBlocking {
        val candidates = listOf("<TOOL>{}</TOOL>", "<action>{}</action>",
            """{"type":"timer","seconds":60}""")
        for (control in candidates) {
            val first = Compute()
            val gate = recovery()
            assertSame(first, runCatching { gate.reply({ throw first }, { control }, {}) }.exceptionOrNull())
            assertFalse(gate.recovered)
        }
    }

    @Test fun ordinaryAgentRetainsCompletedToolReceiptAndDoesNotReplayIt() = runBlocking {
        val dir = Files.createTempDirectory("aurora-nano-recovery-").toFile()
        try {
            var turns = 0
            var retryInput = ""
            val model = object : AgentModel {
                override suspend fun limit() = 8192
                override suspend fun count(system: String, text: String) = 256
                override suspend fun reply(system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit): String {
                    turns++
                    if (turns == 1) return """<tool>{"name":"write_file","path":"notatka.md","content":"Gotowa notatka"}</tool>"""
                    throw Compute()
                }
            }
            val chat = Session()
            chat.add(Role.USER, "Zrób notatka.md z tekstem Gotowa notatka.")
            val gate = recovery()
            AgentLoop(model, Workspace(dir), {}, {}, {}, turnReply = { system, input, limit, chunk ->
                gate.reply({ model.reply(system, input, limit, it) }, {
                    retryInput = input
                    "Notatka jest gotowa."
                }, chunk)
            }).run(chat)
            assertEquals(2, turns)
            assertTrue(gate.recovered)
            assertTrue(retryInput.contains("notatka.md"))
            assertTrue(retryInput.contains("\"role\":\"tool\""))
            assertEquals("Gotowa notatka", dir.resolve("notatka.md").readText())
            assertEquals(1, chat.messages.count { it.role == Role.TOOL })
            assertEquals("Notatka jest gotowa.", chat.messages.last().text)
            chat.add(Role.NOTICE, NanoChatRecovery.NOTICE, NanoChatRecovery.NOTICE_TOOL)
            assertFalse(chat.context().any { it.tool == NanoChatRecovery.NOTICE_TOOL })
        } finally { dir.deleteRecursively() }
    }
}
