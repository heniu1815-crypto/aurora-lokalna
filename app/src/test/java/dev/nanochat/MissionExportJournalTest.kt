package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class MissionExportJournalTest {
    private class Killed : RuntimeException()
    private val id = "550e8400-e29b-41d4-a716-446655440000"

    private class Sandbox(val root: File) {
        val project = File(root,"project")
        val workspace = File(project,"workspace").apply { check(mkdirs()) }
        var rendered = 0
        fun publish(id: String, data: String, ext: String = "pdf", hook: (MissionExportJournal.Commit) -> Unit = {}) =
            MissionExportJournal(workspace, hook).publish(id, 1, ext, data,
                render = { it.writeText("${++rendered}:$data") },
                verify = { require(it.readText().endsWith(":$data")) })
        fun target(id: String, ext: String = "pdf") = File(workspace, "Aurora-zadanie-${id.take(12)}-1.$ext")
        fun intent(id: String) = File(project, "mission-exports-v1/$id/1")
    }

    private fun sandbox(run: Sandbox.() -> Unit) {
        val root = Files.createTempDirectory("aurora-export-test-").toFile()
        try { Sandbox(root).run() } finally { root.deleteRecursively() }
    }

    @Test fun resumesAtEveryCommittedStageWithoutExtraVisibleFile() {
        for (point in MissionExportJournal.Commit.entries) sandbox {
            assertTrue(runCatching { publish(id,"Treść") { if (it == point) throw Killed() } }.exceptionOrNull() is Killed)
            val exposedBeforeResume = target(id).exists()
            assertEquals(point in listOf(MissionExportJournal.Commit.ARTIFACT_PUBLISHED, MissionExportJournal.Commit.STAGE_REMOVED),
                exposedBeforeResume)
            val recovered = publish(id,"Treść")
            val previousReceipt = point != MissionExportJournal.Commit.STAGE_DURABLE
            assertEquals(previousReceipt, recovered.recovered)
            assertEquals(if (previousReceipt) 1 else 2, rendered)
            assertEquals(1, workspace.listFiles()!!.size)
            assertEquals(recovered.bytes, target(id).length())
            assertFalse(File(intent(id), "stage.pdf").exists())
            assertTrue(publish(id,"Treść").recovered)
            assertEquals(if (previousReceipt) 1 else 2, rendered)
        }
    }

    @Test fun doNotAdoptLegacyOrOverwriteConflictingOutputEvenIfPlausible() = sandbox {
        target(id).writeText("1:Treść")
        assertTrue(runCatching { publish(id,"Treść") }.isFailure)
        assertEquals("1:Treść",target(id).readText())
        assertEquals(0, rendered)

        val second = UUID.randomUUID().toString()
        assertTrue(runCatching { publish(second,"Treść") {
            if (it == MissionExportJournal.Commit.RECEIPT_DURABLE) {
                target(second).writeText("Czyjeś dane")
                throw Killed()
            }
        } }.isFailure)
        assertTrue(runCatching { publish(second,"Treść") }.isFailure)
        assertEquals("Czyjeś dane",target(second).readText())
        assertEquals(1,rendered)
    }

    @Test fun rejectsTamperedStageAndTamperedPublishedFile() = sandbox {
        assertTrue(runCatching { publish(id,"Treść") { if (it == MissionExportJournal.Commit.RECEIPT_DURABLE) throw Killed() } }.isFailure)
        File(intent(id),"stage.pdf").writeText("9:Treść") // same size, different bytes
        assertTrue(runCatching { publish(id,"Treść") }.isFailure)
        assertFalse(target(id).exists())

        val second = UUID.randomUUID().toString()
        publish(second,"Treść")
        target(second).writeText("9:Treść")
        assertTrue(runCatching { publish(second,"Treść") }.isFailure)
        assertEquals("9:Treść",target(second).readText())
    }

    @Test fun doesNotResumeChangedInputFormatOrDeletedCompletedDocument() = sandbox {
        publish(id,"Treść")
        assertTrue(runCatching { publish(id,"Inna") }.isFailure)
        assertTrue(runCatching { publish(id,"Treść","txt") }.isFailure)
        target(id).delete()
        assertTrue(runCatching { publish(id,"Treść") }.isFailure)
        assertEquals(1, rendered)
        assertEquals(emptyList<File>(), workspace.listFiles()!!.toList())
    }

    @Test fun projectIsolationAndEveryExportExtension() = sandbox {
        for ((i, ext) in listOf("txt", "md", "pdf", "docx", "xlsx", "csv", "html").withIndex()) {
            val transfer = UUID.randomUUID().toString()
            val one = publish(transfer,"Polski $i",ext)
            assertEquals("Polski $i", target(transfer,ext).readText().substringAfter(':'))
            assertFalse(one.recovered)
            assertTrue(publish(transfer,"Polski $i",ext).recovered)
        }
        val otherRoot = File(root,"other").apply { check(mkdirs()) }
        val other = Sandbox(otherRoot)
        publish(id,"Projekt A","txt")
        other.publish(id,"Projekt B","txt")
        assertEquals("Projekt A",target(id,"txt").readText().substringAfter(':'))
        assertEquals("Projekt B",other.target(id,"txt").readText().substringAfter(':'))
    }

    @Test fun interruptedWriterAndMalformedReceiptNeverBecomeVisible() = sandbox {
        val journal = MissionExportJournal(workspace)
        val abort = runCatching { journal.publish(id,1,"pdf","Treść",render = {
            it.writeText("przerwany plik")
            throw Killed()
        },verify = { fail("Częściowy plik nie powinien dotrzeć do weryfikacji.") }) }
        assertTrue(abort.exceptionOrNull() is Killed)
        assertFalse(target(id).exists())
        assertFalse(publish(id,"Treść").recovered)
        File(intent(id),"prepared").writeText("nieprawidłowy rejestr")
        assertTrue(runCatching { publish(id,"Treść") }.isFailure)
        assertTrue(target(id).exists())
    }
    @Test fun legacyPreparedLinkAndStaleScratchFileStillRecover() = sandbox {
        assertThrows(Killed::class.java) {
            publish(id, "Treść") { if (it == MissionExportJournal.Commit.RECEIPT_DURABLE) throw Killed() }
        }
        val prepared = File(intent(id), "prepared")
        val temporary = File(intent(id), "prepared.tmp")
        Files.createLink(temporary.toPath(), prepared.toPath()) // old on-disk journal shape
        assertTrue(publish(id, "Treść").recovered)
        assertTrue(prepared.isFile)
        assertFalse(temporary.exists())
        assertEquals("1:Treść", target(id).readText())

        val second = UUID.randomUUID().toString()
        assertThrows(Killed::class.java) {
            publish(second, "Inne") { if (it == MissionExportJournal.Commit.STAGE_DURABLE) throw Killed() }
        }
        File(intent(second), "prepared.tmp").writeText("częściowy zapis z wcześniejszej próby")
        assertFalse(publish(second, "Inne").recovered)
        assertTrue(target(second).readText().endsWith(":Inne"))
        assertFalse(File(intent(second), "prepared.tmp").exists())
    }

    @Test fun conflictDetectedInPublicationWindowDoesNotOverwrite() = sandbox {
        val e = assertThrows(IllegalStateException::class.java) {
            publish(id, "Treść") {
                if (it == MissionExportJournal.Commit.RECEIPT_DURABLE) target(id).writeText("Oryginał")
            }
        }
        assertFalse(e.message.orEmpty().contains(workspace.path))
        assertEquals("Oryginał", target(id).readText())
        assertFalse(runCatching { publish(id, "Treść") }.isSuccess)
    }

    @Test fun preparedTextRecoveryDoesNotRereadSourcesAndRejectsChangedSnapshot() = sandbox {
        for (point in MissionExportJournal.Commit.entries) {
            val current = UUID.randomUUID().toString()
            val original = "Oferta B — 125 zł"
            val originalJournal = MissionExportJournal(workspace) { if (it == point) throw Killed() }
            assertThrows(Killed::class.java) {
                originalJournal.publish(current, 1, "md", original,
                    render = { it.writeText(original) }, verify = { assertEquals(original, it.readText()) })
            }
            val fresh = MissionExportJournal(workspace)
            val restored = fresh.recoverText(current, 1, 200) { assertEquals(original, it) }
            if (point == MissionExportJournal.Commit.STAGE_DURABLE) {
                assertNull(restored)
                assertFalse(target(current, "md").exists())
            } else {
                assertEquals(original, restored)
                assertEquals(original, target(current, "md").readText())
                target(current, "md").writeText("Oferta B — 235 zł")
                assertThrows(IllegalStateException::class.java) { fresh.recoverText(current, 1, 200) {} }
            }
        }
    }

}
