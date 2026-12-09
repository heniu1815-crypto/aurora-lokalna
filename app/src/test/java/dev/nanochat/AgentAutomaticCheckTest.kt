package dev.nanochat

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentAutomaticCheckTest {
    @Test fun calculationBypassesModelAndComplexDraftIsCheckedBeforePublication() = runBlocking {
        val dir = Files.createTempDirectory("aurora-agent-review-").toFile()
        try {
            var calls = 0
            val backend = object : AgentModel {
                override suspend fun limit() = 8192
                override suspend fun count(system: String, text: String) = 256
                override suspend fun reply(system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit): String {
                    calls++
                    return when (calls) {
                        1 -> "5 + 6 = 19".also(onChunk)
                        else -> "5 + 6 = 11"
                    }
                }
            }
            val chat = Session()
            val visibleDrafts = arrayListOf<String>()
            val agent = AgentLoop(backend, Workspace(dir), {}, {}, {
                visibleDrafts += chat.messages.lastOrNull()?.text.orEmpty()
            }, conciseProtocol = true)
            chat.add(Role.USER, "Oblicz 7 + 4")
            agent.run(chat)
            assertEquals(0, calls)
            assertEquals("11", chat.messages.last().text)
            chat.add(Role.USER, "Sprawdź sumę prowizji: 5 i 6")
            agent.run(chat)
            assertEquals(2, calls)
            assertEquals("5 + 6 = 11", chat.messages.last().text)
            assertFalse(visibleDrafts.any { it.contains("= 19") })
        } finally { dir.deleteRecursively() }
    }
}
