package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VaultRestoreJournalTest {
    private class Killed : Error()

    private class Fixture(root: File) {
        val privateRoot = File(root,"private").apply { check(mkdir()) }
        private val filesRoot = File(root,"files").apply { check(mkdir()) }
        val project = File(filesRoot,"workspace").apply { check(mkdir()) }
        val stage get() = File(privateRoot,"vault-restore-journal-v1")
        fun journal(hook: (VaultRestoreJournal.Commit,Int) -> Unit = { _, _ -> }) =
            VaultRestoreJournal(privateRoot, 20, { name ->
                require(name in setOf("a.txt","b.txt","c.txt"))
                File(project,name)
            }, hook)
        fun prepare(journal: VaultRestoreJournal): List<Pair<String, File>> {
            val root = journal.begin()
            return listOf("a.txt","b.txt","c.txt").mapIndexed { i,name ->
                name to File(root,i.toString()).apply { writeText("Treść źródłowa $name.") }
            }
        }
        fun dest(name: String) = File(project,name)
    }

    private fun fixture(block: Fixture.() -> Unit) {
        val root = Files.createTempDirectory("vault-restore-test-").toFile()
        try { Fixture(root).block() } finally { root.deleteRecursively() }
    }

    @Test fun processDeathAfterEachCommitRollsBackBeforeCommitAndKeepsCompleted() {
        for (point in VaultRestoreJournal.Commit.entries) fixture {
            val j = journal { status, index ->
                if (point == status && (point != VaultRestoreJournal.Commit.LINKED || index == 2)) throw Killed()
            }
            assertTrue(runCatching { j.publish(prepare(j)) }.exceptionOrNull() is Killed)
            val finished = point in setOf(VaultRestoreJournal.Commit.COMMITTED,VaultRestoreJournal.Commit.MANIFEST_REMOVED)
            val expected = if (point == VaultRestoreJournal.Commit.LINKED) 2 else 0
            assertEquals(expected, journal().recover())
            assertEquals(if (finished) 3 else 0, project.listFiles()!!.size)
            assertFalse(stage.exists())
            assertEquals(0, journal().recover())
        }
    }

    @Test fun conflictingTargetNeverOverwritesAndUncommittedLinksRollBack() = fixture {
        dest("b.txt").writeText("Wcześniejszy plik")
        val j = journal()
        assertTrue(runCatching { j.publish(prepare(j)) }.isFailure)
        assertTrue(dest("a.txt").isFile)
        assertEquals(1,journal().recover())
        assertFalse(dest("a.txt").exists())
        assertEquals("Wcześniejszy plik",dest("b.txt").readText())
        assertFalse(dest("c.txt").exists())
    }

    @Test fun identicalIndependentFileAndChangedInodeContentAreNotDeleted() = fixture {
        val j = journal { status, index -> if (status == VaultRestoreJournal.Commit.LINKED && index == 2) throw Killed() }
        assertTrue(runCatching { j.publish(prepare(j)) }.exceptionOrNull() is Killed)
        val same = dest("a.txt").readText()
        assertTrue(dest("a.txt").delete())
        dest("a.txt").writeText(same) // same bytes, unrelated inode
        dest("b.txt").writeText("Zmieniona treść") // same inode, different bytes
        assertEquals(0,journal().recover())
        assertEquals(same,dest("a.txt").readText())
        assertEquals("Zmieniona treść",dest("b.txt").readText())
        assertFalse(stage.exists())
    }

    @Test fun neverUsesMalformedJournalAndLeavesExistingFilesAlone() = fixture {
        val j = journal { status, index -> if (status == VaultRestoreJournal.Commit.LINKED && index == 1) throw Killed() }
        assertTrue(runCatching { j.publish(prepare(j)) }.exceptionOrNull() is Killed)
        val expected = dest("a.txt").readText()
        // Replace rather than alter a published document or a staged source.
        File(stage,"prepared").writeText("""{"schema":1,"files":[{"name":"../../escape","ordinal":0,"length":1,"sha256":"${"a".repeat(64)}"}]}""")
        assertTrue(runCatching { journal().recover() }.isFailure)
        assertEquals(expected,dest("a.txt").readText())
        assertTrue(stage.exists())
    }

    @Test fun unverifiedStageDisappearsAndSuccessfulCommitReturnsFileCount() = fixture {
        prepare(journal()) // interrupted immediately after decryption into stage
        assertEquals(0, journal().recover())
        assertFalse(stage.exists())
        val j = journal()
        assertEquals(3,j.publish(prepare(j)))
        assertTrue(dest("c.txt").isFile)
        assertFalse(stage.exists())
    }
}
