package dev.nanochat

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModelCandidateSwitchTest {
    private class Trial(val directory: File) {
        val old = File(directory, "old.gguf").apply { writeText("working bytes") }
        val staged = File(directory, "import-24.part").apply { writeText("candidate bytes") }
        val target = File(directory, "candidate.gguf")
        val pointer = File(directory, "pointer").apply { writeText(old.name) }
        fun restored(): String? = pointer.readText().takeIf { File(directory, it).isFile }

        suspend fun activate(
            probe: suspend (File) -> Unit = {},
            checkLive: () -> Unit = {},
            commit: (String) -> Unit = { pointer.writeText(it) },
        ) = ModelCandidateSwitch.activate(staged, target, target.name, probe, checkLive, commit, ::restored)
    }

    private fun around(block: suspend Trial.() -> Unit) {
        val root = Files.createTempDirectory("aurora-model-swap-").toFile()
        try { runBlocking { Trial(root).block() } } finally { root.deleteRecursively() }
    }

    @Test fun failedTrialCannotMutatePointerOrCurrentWeights() = around {
        var wrote = false
        val error = runCatching {
            activate(probe = {
                assertEquals(staged, it)
                assertFalse(target.exists())
                assertEquals(old.name, restored())
                error("backend failed")
            }, commit = { wrote = true })
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertFalse(wrote)
        assertEquals(old.name, restored())
        assertEquals("working bytes", old.readText())
        assertFalse(target.exists())
    }

    @Test fun cancelBetweenProbeAndPublicationLeavesOldSelection() = around {
        val error = runCatching {
            activate(probe = { assertEquals("candidate bytes", it.readText()) }, checkLive = {
                throw CancellationException("Import cancelled")
            })
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(old.name, restored())
        assertFalse(target.exists())
        assertTrue(staged.exists())
    }

    @Test fun successfulProbePrecedesPublicationAndPointerReadBack() = around {
        val selected = activate(probe = {
            assertFalse(target.exists())
            assertEquals(old.name, restored())
        }, commit = {
            assertEquals("candidate bytes", target.readText())
            assertTrue(old.isFile)
            pointer.writeText(it)
        })
        assertEquals(target.name, restored())
        assertEquals(target.name, selected)
        assertFalse(staged.exists())
        assertEquals("working bytes", old.readText())
    }

    @Test fun rejectedPointerWriteNeverDeletesEitherPossibleModel() = around {
        val error = runCatching { activate(commit = { error("Storage failed") }) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals(old.name, restored())
        assertEquals("working bytes", old.readText())
        assertEquals("candidate bytes", target.readText())
    }

    @Test fun selectionConfirmedOnDiskDespiteReportedWriteErrorIsNotDiscarded() = around {
        val selection = activate(commit = {
            pointer.writeText(it)
            error("Failure just after pointer committed")
        })
        assertEquals(selection, restored())
        assertEquals("candidate bytes", target.readText())
        assertTrue(old.isFile)
    }
}
