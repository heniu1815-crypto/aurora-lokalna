package dev.nanochat

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class RevisionStudioTest {
    @get:Rule val temp = TemporaryFolder()

    private fun studio(folder: File) = RevisionStudio(folder, { name ->
        require('/' !in name && '\\' !in name)
        File(folder, name)
    }, 128 * 1024)

    private fun proposal(folder: File, before: String = "Raz\r\nDwa\r\n", after: String = "Raz\r\nTrzy\r\n"): RevisionReview {
        File(folder, "oryginal.md").writeText(before)
        File(folder, "kandydat.md").writeText(after)
        val store = studio(folder)
        store.record(RevisionReceipt("oryginal.md", "kandydat.md",
            sha256(before.encodeToByteArray()), sha256(after.encodeToByteArray()), 1))
        return store.compare("oryginal.md", "kandydat.md")
    }

    @Test fun comparisonKeepsLineEndingChangesAndMarksAdditionAndRemoval() {
        val d = RevisionDiff.compare("Identycznie\nWiersz\r\nKońcówka\n", "Identycznie\nWiersz\nKońcówka\n")
        assertEquals(1, d.added)
        assertEquals(1, d.removed)
        assertTrue(d.lines.any { it.kind == RevisionLineKind.REMOVED && it.text == "Wiersz␍␊" })
        assertTrue(d.lines.any { it.kind == RevisionLineKind.ADDED && it.text == "Wiersz␊" })
        assertFalse(d.limited)
        assertTrue(RevisionDiff.compare("A\nA\n", "A\nA\n").lines.isEmpty())
    }

    @Test fun guardedApplyKeepsExactOriginalAcrossRestartAndUndo() {
        val folder = temp.newFolder()
        val r = proposal(folder, "\uFEFFRaz\r\nDwa\r\n", "\uFEFFRaz\r\nTrzy\r\n")
        val src = File(folder, "oryginal.md")
        val candidate = File(folder, "kandydat.md")
        val oldBytes = src.readBytes()
        assertTrue(r.mayApply)
        val b = studio(folder).apply(r)
        assertArrayEquals(candidate.readBytes(), src.readBytes())
        val newStudio = studio(folder)
        assertEquals(listOf(b), newStudio.backups())
        newStudio.undo(b)
        assertArrayEquals(oldBytes, src.readBytes())
        assertThrows(IllegalArgumentException::class.java) { newStudio.undo(b) }
    }

    @Test fun staleSourceOrProposalCannotApply() {
        for (name in listOf("oryginal.md", "kandydat.md")) {
            val folder = temp.newFolder()
            val r = proposal(folder)
            File(folder, name).appendText("Ręczna zmiana.")
            val initial = File(folder, "oryginal.md").readBytes()
            assertFalse(studio(folder).compare(r.source, r.candidate).mayApply)
            assertThrows(IllegalStateException::class.java) { studio(folder).apply(r) }
            assertArrayEquals(initial, File(folder, "oryginal.md").readBytes())
            assertTrue(studio(folder).backups().isEmpty())
        }
    }

    @Test fun twoOrdinaryFilesOrSameNamesInOtherProjectAreNeverAuthorization() {
        val p1 = temp.newFolder()
        val r = proposal(p1)
        val p2 = temp.newFolder()
        for (name in listOf(r.source, r.candidate)) File(p1, name).copyTo(File(p2, name))
        assertTrue(studio(p2).proposals().isEmpty())
        assertFalse(studio(p2).compare(r.source, r.candidate).mayApply)
        assertThrows(IllegalStateException::class.java) { studio(p2).apply(r) }
    }

    @Test fun undoRefusesNewerEditsAndTamperedBackup() {
        val folder = temp.newFolder()
        val r = proposal(folder)
        val b = studio(folder).apply(r)
        val src = File(folder, r.source)
        val expected = src.readText()
        src.appendText("Nowsza treść.")
        assertThrows(IllegalArgumentException::class.java) { studio(folder).undo(b) }
        assertTrue(src.readText().endsWith("Nowsza treść."))
        src.writeText(expected)
        File(folder, ".aurora-version-studio/" + b.id + ".original").writeText("Fałszywa kopia")
        assertThrows(IllegalArgumentException::class.java) { studio(folder).undo(b) }
        assertEquals(expected, src.readText())
    }

    @Test fun refusesSymlinkAndKeepsLargeDiffReadOnly() {
        val folder = temp.newFolder()
        val contents = (1..1500).joinToString("\n") { "Lewa " + it }
        val update = (1..1500).joinToString("\n") { "Prawa " + it }
        val r = proposal(folder, contents, update)
        assertTrue(r.previewLimited)
        assertFalse(r.mayApply)
        assertThrows(IllegalStateException::class.java) { studio(folder).apply(r) }
        val link = File(folder, "link.md")
        Files.createSymbolicLink(link.toPath(), File(folder, r.source).toPath())
        assertThrows(IllegalArgumentException::class.java) { studio(folder).compare(link.name, r.candidate) }
    }
}
